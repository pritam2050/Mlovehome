package com.example.firmware

import com.example.data.firebase.ActiveFirebaseConfig
import com.example.data.firebase.FirebaseConfigProvider
import com.example.data.model.Device
import com.example.data.model.Endpoint
import java.util.Locale

enum class BoardType(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val provisioningTransport: String,
) {
    ESP32(
        id = Device.BOARD_ESP32,
        displayName = "ESP32 DevKit",
        subtitle = "16 Safe Relays • HappyHome-Setup AP / BLE",
        provisioningTransport = "Wi-Fi AP (HappyHome-Setup) & BLE",
    ),
    ESP8266(
        id = Device.BOARD_ESP8266,
        displayName = "NodeMCU ESP8266",
        subtitle = "ESP-12E • Wi-Fi SoftAP Portal",
        provisioningTransport = "Wi-Fi Access Point (SoftAP)",
    );

    companion object {
        fun fromString(raw: String?): BoardType {
            return if (raw.equals(ESP32.id, ignoreCase = true)) ESP32 else ESP8266
        }
    }
}

enum class FirmwareLanguage(
    val label: String,
    val extension: String,
    val ideName: String,
) {
    ARDUINO_CPP("Arduino C++", ".ino", "Arduino IDE"),
    MICROPYTHON("MicroPython", ".py", "Thonny IDE"),
}

data class PinOption(
    val pinCode: String,
    val gpioNumber: Int,
    val label: String,
    val isAdc: Boolean = false,
)

/**
 * Generates compile-ready ESP32 & ESP8266 firmware by dynamically injecting the active
 * Firebase project credentials resolved at runtime from [FirebaseConfigProvider].
 *
 * ESP32 Arduino (.ino) strictly adheres to the 6-library whitelist
 * (WiFi, HTTPClient, WiFiClientSecure, ArduinoJson v6, WebServer, Preferences),
 * 16 safe active-low relay slots (R1-R16), GPIO 36 analog input, GPIO 23 factory reset,
 * HappyHome-Setup captive AP provisioning, Firestore REST v1 polling, and local LAN fallback.
 */
object FirmwareGenerator {

    const val SETUP_AP_SSID = "HappyHome-Setup"
    const val SENSOR_A0_GPIO = 36
    const val RESET_PIN_GPIO = 23

    // Exact 16 Safe ESP32 Relay Outputs (GPIO 23 reserved for Factory Reset, GPIO 36 for SENSOR_A0)
    val esp32RelayPins: List<PinOption> = listOf(
        PinOption("R1", 13, "R1 (GPIO 13)"),
        PinOption("R2", 12, "R2 (GPIO 12)"),
        PinOption("R3", 14, "R3 (GPIO 14)"),
        PinOption("R4", 27, "R4 (GPIO 27)"),
        PinOption("R5", 26, "R5 (GPIO 26)"),
        PinOption("R6", 25, "R6 (GPIO 25)"),
        PinOption("R7", 33, "R7 (GPIO 33)"),
        PinOption("R8", 32, "R8 (GPIO 32)"),
        PinOption("R9", 19, "R9 (GPIO 19)"),
        PinOption("R10", 18, "R10 (GPIO 18)"),
        PinOption("R11", 5, "R11 (GPIO 5)"),
        PinOption("R12", 17, "R12 (GPIO 17)"),
        PinOption("R13", 16, "R13 (GPIO 16)"),
        PinOption("R14", 4, "R14 (GPIO 4)"),
        PinOption("R15", 2, "R15 (GPIO 2)"),
        PinOption("R16", 15, "R16 (GPIO 15)"),
    )

    private val esp32AnalogPins: List<PinOption> = listOf(
        PinOption("A0", SENSOR_A0_GPIO, "A0 / SENSOR_A0 (GPIO 36 • VP)", isAdc = true),
    )

    private val esp8266DigitalPins: List<PinOption> = listOf(
        PinOption("D0", 16, "D0 (GPIO 16)"),
        PinOption("D1", 5, "D1 (GPIO 5 / SCL)"),
        PinOption("D2", 4, "D2 (GPIO 4 / SDA)"),
        PinOption("D3", 0, "D3 (GPIO 0)"),
        PinOption("D4", 2, "D4 (GPIO 2 / LED)"),
        PinOption("D5", 14, "D5 (GPIO 14)"),
        PinOption("D6", 12, "D6 (GPIO 12)"),
        PinOption("D7", 13, "D7 (GPIO 13)"),
        PinOption("D8", 15, "D8 (GPIO 15)"),
    )

    private val esp8266AnalogPins: List<PinOption> = listOf(
        PinOption("A0", 0, "A0 (ADC0 • 0-3.3V)", isAdc = true),
    )

    fun defaultFirestoreNodeUrl(
        nodeId: String,
        firebaseConfig: ActiveFirebaseConfig = FirebaseConfigProvider.getActiveConfig(),
    ): String {
        return firebaseConfig.defaultFirestoreNodeUrl(nodeId)
    }

    fun pinsForBoard(boardType: BoardType, analogOnly: Boolean = false): List<PinOption> {
        return when (boardType) {
            BoardType.ESP32 -> if (analogOnly) esp32AnalogPins else esp32RelayPins + esp32AnalogPins
            BoardType.ESP8266 -> if (analogOnly) esp8266AnalogPins else esp8266DigitalPins + esp8266AnalogPins
        }
    }

    /**
     * Strips any UI display suffix (e.g., `"R1 (GPIO 13)"` -> `"R1"`, `"D1 (GPIO 5 / SCL)"` -> `"D1"`)
     * and returns the clean uppercase pin token.
     */
    fun stripPinDisplaySuffix(pinCode: String): String {
        return pinCode.trim()
            .substringBefore(" (")
            .substringBefore("(")
            .substringBefore(" /")
            .trim()
            .uppercase(Locale.US)
    }

    /**
     * Normalizes an ESP32 pin code (`"R1"`-`"R16"`, `"R1 (GPIO 13)"`, `"GPIO13"`, or `"13"`)
     * into its canonical `"R1"`-`"R16"` slot. Deliberately ignores ESP8266 D-pins (`"D0"`-`"D8"`).
     */
    fun normalizeEsp32RelayPin(pinCode: String): String? {
        val upper = stripPinDisplaySuffix(pinCode)
        if (upper.startsWith("D") || upper == "A0") return null
        esp32RelayPins.firstOrNull { it.pinCode == upper }?.let { return it.pinCode }
        if (!upper.startsWith("GPIO") && upper.any { !it.isDigit() }) return null
        val gpio = extractGpioNum(upper) ?: return null
        return esp32RelayPins.firstOrNull { it.gpioNumber == gpio }?.pinCode
    }

    /**
     * Normalizes any relay/sensor pin identifier strictly to canonical Firestore & firmware keys:
     * - ESP32: `"R1"`..`"R16"` or `"A0"`
     * - ESP8266: `"D0"`..`"D8"` or `"A0"`
     */
    fun normalizeCanonicalPin(pinCode: String, isEsp32: Boolean): String {
        val stripped = stripPinDisplaySuffix(pinCode)
        if (stripped == "A0") return "A0"
        return if (isEsp32) {
            normalizeEsp32RelayPin(stripped) ?: stripped
        } else {
            esp8266DigitalPins.firstOrNull { it.pinCode == stripped }?.pinCode ?: stripped
        }
    }

    fun esp8266CaptivePortalBoilerplate(): String = """
        // ============================================================================
        // MyLoveHome — ESP8266 Wi-Fi Captive Portal Provisioning Sketch
        // Flash this sketch via Arduino IDE BEFORE tapping "Add" in MyLoveHome.
        // Board: NodeMCU 1.0 (ESP-12E Module) • Requires: ArduinoJson v6
        // ============================================================================
        #include <ESP8266WiFi.h>
        #include <ESP8266WebServer.h>
        #include <ArduinoJson.h>
        #include <EEPROM.h>

        #define D0 16
        #define D1 5
        #define D2 4
        #define D3 0
        #define D4 2
        #define D5 14
        #define D6 12
        #define D7 13
        #define D8 15

        const char* SETUP_AP_SSID = "$SETUP_AP_SSID";
        ESP8266WebServer server(80);

        void sendCors() {
          server.sendHeader("Access-Control-Allow-Origin", "*");
          server.sendHeader("Access-Control-Allow-Headers", "*");
          server.sendHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        }

        void handleOptions() {
          sendCors();
          server.sendHeader("Connection", "close");
          server.send(204);
        }

        void handleRoot() {
          sendCors();
          server.sendHeader("Connection", "close");
          server.send(200, "application/json",
            "{\"status\":\"ready\",\"ap\":\"$SETUP_AP_SSID\",\"board\":\"ESP8266\",\"ip\":\"" + WiFi.softAPIP().toString() + "\"}");
        }

        void handleStatus() {
          sendCors();
          DynamicJsonDocument doc(512);
          doc["success"] = true;
          doc["nodeId"] = "";
          doc["macAddress"] = WiFi.macAddress();
          doc["ipAddress"] = WiFi.softAPIP().toString();
          doc["rssi"] = 0;
          doc["analogA0"] = analogRead(A0);
          String out;
          serializeJson(doc, out);
          server.sendHeader("Connection", "close");
          server.send(200, "application/json", out);
        }

        void handleConfig() {
          sendCors();
          DynamicJsonDocument doc(1024);
          if (deserializeJson(doc, server.arg("plain"))) {
            server.sendHeader("Connection", "close");
            server.send(400, "application/json", "{\"success\":false,\"error\":\"Invalid JSON\"}");
            return;
          }
          String ssid = doc["ssid"] | "";
          String pass = doc["password"] | "";
          if (ssid.length() == 0) {
            server.sendHeader("Connection", "close");
            server.send(400, "application/json", "{\"success\":false,\"error\":\"SSID is required\"}");
            return;
          }
          EEPROM.begin(128);
          for (int i = 0; i < 64; i++) EEPROM.write(i, i < (int)ssid.length() ? ssid[i] : 0);
          for (int i = 0; i < 64; i++) EEPROM.write(64 + i, i < (int)pass.length() ? pass[i] : 0);
          EEPROM.commit();
          Serial.printf("[SETUP] Saved Wi-Fi SSID='%s'. Flushing HTTP 200 before reboot...\n", ssid.c_str());
          server.sendHeader("Connection", "close");
          server.send(200, "application/json", "{\"success\":true}");
          delay(1500);
          ESP.restart();
        }

        void setup() {
          Serial.begin(115200);
          delay(200);
          WiFi.disconnect(true);
          WiFi.mode(WIFI_AP);
          delay(100);
          IPAddress apIP(192, 168, 4, 1);
          IPAddress netMask(255, 255, 255, 0);
          WiFi.softAPConfig(apIP, apIP, netMask);
          bool apOk = WiFi.softAP(SETUP_AP_SSID);
          delay(250);
          if (WiFi.softAPIP() != apIP) {
            WiFi.softAPConfig(apIP, apIP, netMask);
          }

          server.on("/", HTTP_GET, handleRoot);
          server.on("/status", HTTP_GET, handleStatus);
          server.on("/status", HTTP_OPTIONS, handleOptions);
          server.on("/config", HTTP_POST, handleConfig);
          server.on("/config", HTTP_OPTIONS, handleOptions);
          server.onNotFound([]() {
            sendCors();
            server.sendHeader("Connection", "close");
            server.send(404, "application/json", "{\"success\":false,\"error\":\"Not found\"}");
          });
          server.begin();
          Serial.printf("[SETUP] SoftAP '%s' %s @ %s\n", SETUP_AP_SSID, apOk ? "READY" : "FAILED", WiFi.softAPIP().toString().c_str());
          Serial.println("[SETUP] HTTP Server listening on http://192.168.4.1:80 (GET /, GET /status, POST /config)");
        }

        void loop() {
          server.handleClient();
          yield();
        }
    """.trimIndent()

    fun esp32CaptivePortalBoilerplate(): String = """
        // ============================================================================
        // MyLoveHome — ESP32 Quick Captive Portal Setup Sketch (Arduino IDE)
        // Flash this (or the full ESP32 sketch from Firmware Viewer) BEFORE pairing.
        // Board: ESP32 Dev Module • Requires: ArduinoJson v6
        // ============================================================================
        #include <WiFi.h>
        #include <WebServer.h>
        #include <ArduinoJson.h>
        #include <Preferences.h>

        const char* SETUP_AP_SSID = "$SETUP_AP_SSID";
        WebServer server(80);
        Preferences preferences;

        void sendCors() {
          server.sendHeader("Access-Control-Allow-Origin", "*");
          server.sendHeader("Access-Control-Allow-Headers", "*");
          server.sendHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        }

        void handleOptions() {
          sendCors();
          server.sendHeader("Connection", "close");
          server.send(204);
        }

        void handleRoot() {
          sendCors();
          server.sendHeader("Connection", "close");
          server.send(200, "application/json",
            "{\"status\":\"ready\",\"ap\":\"$SETUP_AP_SSID\",\"board\":\"ESP32\",\"ip\":\"" + WiFi.softAPIP().toString() + "\"}");
        }

        void handleStatus() {
          sendCors();
          DynamicJsonDocument doc(512);
          doc["success"] = true;
          doc["nodeId"] = "";
          doc["macAddress"] = WiFi.macAddress();
          doc["ipAddress"] = WiFi.softAPIP().toString();
          doc["rssi"] = 0;
          doc["analogA0"] = analogRead(36);
          String out;
          serializeJson(doc, out);
          server.sendHeader("Connection", "close");
          server.send(200, "application/json", out);
        }

        void handleConfig() {
          sendCors();
          DynamicJsonDocument doc(1024);
          if (deserializeJson(doc, server.arg("plain"))) {
            server.sendHeader("Connection", "close");
            server.send(400, "application/json", "{\"success\":false,\"error\":\"Invalid JSON\"}");
            return;
          }
          String ssid = doc["ssid"] | "";
          String pass = doc["password"] | "";
          String apiKey = doc["apiKey"] | "";
          String nodeId = doc["nodeId"] | "";
          String serverUrl = doc["serverUrl"] | "";
          if (ssid.length() == 0) {
            server.sendHeader("Connection", "close");
            server.send(400, "application/json", "{\"success\":false,\"error\":\"SSID is required\"}");
            return;
          }
          preferences.begin("iot-settings", false);
          preferences.putString("ssid", ssid);
          preferences.putString("password", pass);
          if (apiKey.length() > 0) preferences.putString("apiKey", apiKey);
          if (nodeId.length() > 0) preferences.putString("nodeId", nodeId);
          if (serverUrl.length() > 0) preferences.putString("serverUrl", serverUrl);
          preferences.end();
          Serial.printf("[SETUP] Saved Wi-Fi SSID='%s' to NVS. Flushing HTTP 200 before reboot...\n", ssid.c_str());
          server.sendHeader("Connection", "close");
          server.send(200, "application/json", "{\"success\":true}");
          delay(1500);
          ESP.restart();
        }

        void setup() {
          Serial.begin(115200);
          delay(200);
          WiFi.disconnect(true);
          WiFi.mode(WIFI_AP);
          delay(100);
          IPAddress apIP(192, 168, 4, 1);
          IPAddress netMask(255, 255, 255, 0);
          WiFi.softAPConfig(apIP, apIP, netMask);
          bool apOk = WiFi.softAP(SETUP_AP_SSID);
          delay(250);
          if (WiFi.softAPIP() != apIP) {
            WiFi.softAPConfig(apIP, apIP, netMask);
          }

          server.on("/", HTTP_GET, handleRoot);
          server.on("/status", HTTP_GET, handleStatus);
          server.on("/status", HTTP_OPTIONS, handleOptions);
          server.on("/config", HTTP_POST, handleConfig);
          server.on("/config", HTTP_OPTIONS, handleOptions);
          server.onNotFound([]() {
            sendCors();
            server.sendHeader("Connection", "close");
            server.send(404, "application/json", "{\"success\":false,\"error\":\"Not found\"}");
          });
          server.begin();
          Serial.printf("[SETUP] SoftAP '%s' %s @ %s\n", SETUP_AP_SSID, apOk ? "READY" : "FAILED", WiFi.softAPIP().toString().c_str());
          Serial.println("[SETUP] HTTP Server listening on http://192.168.4.1:80 (GET /, GET /status, POST /config)");
        }

        void loop() {
          server.handleClient();
          delay(2);
        }
    """.trimIndent()

    fun generateFirmware(
        device: Device,
        endpoints: List<Endpoint>,
        language: FirmwareLanguage,
        firebaseConfig: ActiveFirebaseConfig = FirebaseConfigProvider.getActiveConfig(),
        defaultWifiSsid: String = "",
        defaultWifiPass: String = "",
        relayActiveLow: Boolean = true,
    ): String {
        val board = BoardType.fromString(device.boardType)
        return when (language) {
            FirmwareLanguage.ARDUINO_CPP -> {
                if (board == BoardType.ESP32) {
                    generateEsp32ArduinoCpp(
                        device = device,
                        endpoints = endpoints,
                        firebaseConfig = firebaseConfig,
                        defaultWifiSsid = defaultWifiSsid,
                        defaultWifiPass = defaultWifiPass,
                        relayActiveLow = relayActiveLow,
                    )
                } else {
                    generateEsp8266ArduinoCpp(
                        device = device,
                        endpoints = endpoints,
                        firebaseConfig = firebaseConfig,
                        defaultWifiSsid = defaultWifiSsid,
                        defaultWifiPass = defaultWifiPass,
                        relayActiveLow = relayActiveLow,
                    )
                }
            }
            FirmwareLanguage.MICROPYTHON -> generateMicroPython(
                device = device,
                board = board,
                endpoints = endpoints,
                firebaseConfig = firebaseConfig,
                defaultWifiSsid = defaultWifiSsid,
                defaultWifiPass = defaultWifiPass,
                relayActiveLow = relayActiveLow,
            )
        }
    }

    /**
     * Generates the exact compile-ready ESP32 Arduino (.ino) sketch using ONLY the 6 whitelisted
     * libraries, ArduinoJson v6, live Firebase project credentials from [firebaseConfig],
     * 16 configurable-polarity relays (R1-R16, Active-LOW default), GPIO 36 analog sensor,
     * GPIO 23 factory reset, HappyHome-Setup captive AP, optional default Wi-Fi fallback,
     * Firestore REST v1 polling & server-timestamp heartbeat (`devices/{deviceId}`), and local LAN fallback.
     */
    private fun generateEsp32ArduinoCpp(
        device: Device,
        endpoints: List<Endpoint>,
        firebaseConfig: ActiveFirebaseConfig,
        defaultWifiSsid: String = "",
        defaultWifiPass: String = "",
        relayActiveLow: Boolean = true,
    ): String {
        val nodeId = sanitizeCString(device.deviceId.ifBlank { "esp32_node_01" })
        val nodeName = sanitizeCString(device.name.ifBlank { "MyLoveHome ESP32" })
        val macAddr = sanitizeCString(device.macAddress.ifBlank { "AA:BB:CC:DD:EE:01" })

        val fbApiKey = sanitizeCString(firebaseConfig.apiKey)
        val fbAuthDomain = sanitizeCString(firebaseConfig.authDomain)
        val fbProjectId = sanitizeCString(firebaseConfig.projectId)
        val fbStorageBucket = sanitizeCString(firebaseConfig.storageBucket)
        val fbSenderId = sanitizeCString(firebaseConfig.messagingSenderId)
        val fbAppId = sanitizeCString(firebaseConfig.appId)
        val fbDatabaseId = sanitizeCString(firebaseConfig.firestoreDatabaseId)
        val cleanDefaultSsid = sanitizeCString(defaultWifiSsid)
        val cleanDefaultPass = sanitizeCString(defaultWifiPass)

        val relayMappingsBySlot = mutableMapOf<String, String>()
        val analogComments = mutableListOf<String>()
        for (ep in endpoints) {
            if (ep.isAnalogSensor) {
                analogComments += "// A0 (GPIO $SENSOR_A0_GPIO) -> ${sanitizeCString(ep.name)}"
            } else {
                val normalized = normalizeEsp32RelayPin(ep.pin)
                if (normalized != null && !relayMappingsBySlot.containsKey(normalized)) {
                    relayMappingsBySlot[normalized] = sanitizeCString(ep.name)
                }
            }
        }

        val mappingCommentBlock = buildString {
            appendLine("// --- CONFIGURED APPLIANCE PIN MAPPING ($nodeName) ---")
            if (relayMappingsBySlot.isEmpty() && analogComments.isEmpty()) {
                appendLine("// No appliances assigned yet in MyLoveHome — all 16 slots (R1-R16) ready.")
            } else {
                for (option in esp32RelayPins) {
                    val assignedName = relayMappingsBySlot[option.pinCode]
                    if (assignedName != null) {
                        appendLine("// ${option.pinCode} (GPIO ${option.gpioNumber}) -> $assignedName")
                    }
                }
                for (line in analogComments) {
                    appendLine(line)
                }
            }
        }.trimEnd()

        return """
// ============================================================================
// MyLoveHome — Production ESP32 Smart Node Firmware (Arduino IDE)
// Node Name : $nodeName
// Node ID   : $nodeId
// MAC Addr  : $macAddr
// Project   : $fbProjectId (dynamically resolved from Android Studio Firebase)
// Requires  : ESP32 Board Package + ArduinoJson v6
// ============================================================================
#include <WiFi.h>
#include <HTTPClient.h>
#include <WiFiClientSecure.h>
#include <ArduinoJson.h>
#include <WebServer.h>
#include <Preferences.h>

// --- ACTIVE FIREBASE PROJECT CONFIGURATION (DYNAMIC FROM GOOGLE-SERVICES) ---
#define FIREBASE_API_KEY "$fbApiKey"
#define FIREBASE_AUTH_DOMAIN "$fbAuthDomain"
#define FIREBASE_PROJECT_ID "$fbProjectId"
#define FIREBASE_STORAGE_BUCKET "$fbStorageBucket"
#define FIREBASE_MESSAGING_SENDER_ID "$fbSenderId"
#define FIREBASE_APP_ID "$fbAppId"
#define FIRESTORE_DATABASE_ID "$fbDatabaseId"

// --- NODE IDENTITY, DEFAULT WI-FI FALLBACK & RELAY POLARITY ---
#define DEFAULT_NODE_ID "$nodeId"
#define DEFAULT_WIFI_SSID "$cleanDefaultSsid"
#define DEFAULT_WIFI_PASS "$cleanDefaultPass"
#define SETUP_AP_SSID "$SETUP_AP_SSID"
#define RELAY_ACTIVE_LOW ${if (relayActiveLow) "true" else "false"}

$mappingCommentBlock

// --- 16 SAFE RELAY OUTPUTS (ACTIVE-LOW DEFAULT OFF) ---
const int PIN_R1  = 13;
const int PIN_R2  = 12;
const int PIN_R3  = 14;
const int PIN_R4  = 27;
const int PIN_R5  = 26;
const int PIN_R6  = 25;
const int PIN_R7  = 33;
const int PIN_R8  = 32;
const int PIN_R9  = 19;
const int PIN_R10 = 18;
const int PIN_R11 = 5;
const int PIN_R12 = 17;
const int PIN_R13 = 16;
const int PIN_R14 = 4;
const int PIN_R15 = 2;
const int PIN_R16 = 15;

// --- ANALOG INPUT & DEDICATED FACTORY RESET PIN ---
const int SENSOR_A0 = 36; // VP Pin / ADC1_CH0 (Input Only)
const int RESET_PIN = 23; // Configured INPUT_PULLUP; hold LOW for 1000ms to factory reset

struct PinMap {
  const char* name;
  int gpio;
};

const int numPins = 16;
PinMap pins[numPins] = {
  { "R1",  PIN_R1  },
  { "R2",  PIN_R2  },
  { "R3",  PIN_R3  },
  { "R4",  PIN_R4  },
  { "R5",  PIN_R5  },
  { "R6",  PIN_R6  },
  { "R7",  PIN_R7  },
  { "R8",  PIN_R8  },
  { "R9",  PIN_R9  },
  { "R10", PIN_R10 },
  { "R11", PIN_R11 },
  { "R12", PIN_R12 },
  { "R13", PIN_R13 },
  { "R14", PIN_R14 },
  { "R15", PIN_R15 },
  { "R16", PIN_R16 }
};

bool pinStates[numPins] = { false };

// --- CORE RUNTIME OBJECTS ---
Preferences preferences;
WebServer server(80);
WiFiClientSecure wifiClient;

// --- NVS CREDENTIALS ("iot-settings") ---
String savedSsid = "";
String savedPassword = "";
String savedApiKey = FIREBASE_API_KEY;
String savedNodeId = DEFAULT_NODE_ID;
String savedServerUrl = "";

// --- FIREBASE AUTH REST TOKEN CACHE (OPTIONAL ANONYMOUS ID TOKEN) ---
String firebaseIdToken = "";
unsigned long tokenObtainedAtMs = 0;
unsigned long lastAuthAttemptMs = 0;
const unsigned long TOKEN_REFRESH_MS = 3000000UL; // 50 minutes
const unsigned long AUTH_RETRY_BACKOFF_MS = 300000UL; // 5 minutes if Anonymous Auth is disabled

bool isSetupMode = false;
unsigned long lastPollMs = 0;
const unsigned long POLL_INTERVAL_MS = 1000;
unsigned long lastHeartbeat = 0;
const unsigned long heartbeatInterval = 20000;
bool initialHeartbeatSent = false;
unsigned long resetPressStartMs = 0;

String buildDefaultFirestoreUrl(const String& nodeId) {
  return String("https://firestore.googleapis.com/v1/projects/") +
    FIREBASE_PROJECT_ID +
    "/databases/" +
    FIRESTORE_DATABASE_ID +
    "/documents/devices/" +
    nodeId;
}

int findPinIndex(const String& pinName) {
  for (int i = 0; i < numPins; i++) {
    if (pinName.equalsIgnoreCase(pins[i].name)) {
      return i;
    }
  }
  return -1;
}

void writeRelay(int gpio, bool turnOn) {
  if (RELAY_ACTIVE_LOW) {
    digitalWrite(gpio, turnOn ? LOW : HIGH);
  } else {
    digitalWrite(gpio, turnOn ? HIGH : LOW);
  }
}

void setRelayPin(int index, bool state, const char* source = "CLOUD", bool forceLog = false) {
  if (index < 0 || index >= numPins) return;
  bool changed = (pinStates[index] != state);
  pinStates[index] = state;
  writeRelay(pins[index].gpio, state);
  if (changed || forceLog) {
    const char* level = RELAY_ACTIVE_LOW ? (state ? "LOW" : "HIGH") : (state ? "HIGH" : "LOW");
    Serial.printf("[RELAY][%s] %s (GPIO %d) -> %s (Pin=%s)\n",
      source, pins[index].name, pins[index].gpio, state ? "ON" : "OFF", level);
  }
}

// --- NVS CREDENTIAL STORAGE ---
void loadCredentials() {
  preferences.begin("iot-settings", true);
  savedSsid = preferences.getString("ssid", "");
  savedPassword = preferences.getString("password", "");
  savedApiKey = preferences.getString("apiKey", FIREBASE_API_KEY);
  savedNodeId = preferences.getString("nodeId", DEFAULT_NODE_ID);
  savedServerUrl = preferences.getString("serverUrl", "");
  preferences.end();

  if (savedSsid.length() == 0 && strlen(DEFAULT_WIFI_SSID) > 0) {
    savedSsid = String(DEFAULT_WIFI_SSID);
    savedPassword = String(DEFAULT_WIFI_PASS);
    Serial.println("[BOOT] NVS Wi-Fi empty — using DEFAULT_WIFI_SSID from sketch");
  }
  if (savedApiKey.length() == 0) {
    savedApiKey = FIREBASE_API_KEY;
  }
  if (savedNodeId.length() == 0) {
    savedNodeId = DEFAULT_NODE_ID;
  }
  if (savedServerUrl.length() == 0 || savedServerUrl.indexOf("/documents/nodes/") >= 0) {
    savedServerUrl = buildDefaultFirestoreUrl(savedNodeId);
  }
}

void saveCredentials() {
  preferences.begin("iot-settings", false);
  preferences.putString("ssid", savedSsid);
  preferences.putString("password", savedPassword);
  preferences.putString("apiKey", savedApiKey);
  preferences.putString("nodeId", savedNodeId);
  preferences.putString("serverUrl", savedServerUrl);
  preferences.end();
}

void resetFactorySettings() {
  Serial.println("[RESET] Factory reset triggered (GPIO 23 held LOW 1000ms). Clearing NVS...");
  preferences.begin("iot-settings", false);
  preferences.clear();
  preferences.end();
  delay(1000);
  ESP.restart();
}

void checkFactoryResetButton() {
  if (digitalRead(RESET_PIN) == LOW) {
    if (resetPressStartMs == 0) {
      resetPressStartMs = millis();
    } else if (millis() - resetPressStartMs >= 1000) {
      resetFactorySettings();
    }
  } else {
    resetPressStartMs = 0;
  }
}

// --- HTTP / CORS HELPERS ---
void sendCorsHeaders() {
  server.sendHeader("Access-Control-Allow-Origin", "*");
  server.sendHeader("Access-Control-Allow-Headers", "*");
  server.sendHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
}

void handleSetupOptions() {
  sendCorsHeaders();
  server.sendHeader("Connection", "close");
  server.send(204);
}

void handleRoot() {
  sendCorsHeaders();
  String modeStr = isSetupMode ? "AP_SETUP" : "STA_ONLINE";
  String ipStr = isSetupMode ? WiFi.softAPIP().toString() : WiFi.localIP().toString();
  server.sendHeader("Connection", "close");
  server.send(200, "application/json",
    "{\"status\":\"ready\",\"mode\":\"" + modeStr + "\",\"ap\":\"" + String(SETUP_AP_SSID) +
    "\",\"nodeId\":\"" + savedNodeId + "\",\"ip\":\"" + ipStr + "\"}");
}

void handleNotFound() {
  sendCorsHeaders();
  Serial.printf("[HTTP] 404 Not Found: %s\n", server.uri().c_str());
  server.sendHeader("Connection", "close");
  server.send(404, "application/json", "{\"success\":false,\"error\":\"Endpoint not found\"}");
}

// --- CAPTIVE AP PROVISIONING ENDPOINT: POST /config ---
void handleSetupConfig() {
  sendCorsHeaders();
  if (!server.hasArg("plain")) {
    server.send(400, "application/json", "{\"success\":false,\"error\":\"Missing JSON body\"}");
    return;
  }

  DynamicJsonDocument doc(1024);
  DeserializationError err = deserializeJson(doc, server.arg("plain"));
  if (err) {
    server.send(400, "application/json", "{\"success\":false,\"error\":\"Invalid JSON\"}");
    return;
  }

  String newSsid = doc["ssid"] | "";
  String newPassword = doc["password"] | "";
  String newApiKey = doc["apiKey"] | FIREBASE_API_KEY;
  String newNodeId = doc["nodeId"] | savedNodeId.c_str();
  String newServerUrl = doc["serverUrl"] | "";

  if (newSsid.length() == 0) {
    server.send(400, "application/json", "{\"success\":false,\"error\":\"SSID is required\"}");
    return;
  }

  if (newApiKey.length() == 0) {
    newApiKey = FIREBASE_API_KEY;
  }
  if (newNodeId.length() == 0) {
    newNodeId = DEFAULT_NODE_ID;
  }
  if (newServerUrl.length() == 0) {
    newServerUrl = buildDefaultFirestoreUrl(newNodeId);
  }

  savedSsid = newSsid;
  savedPassword = newPassword;
  savedApiKey = newApiKey;
  savedNodeId = newNodeId;
  savedServerUrl = newServerUrl;

  saveCredentials();
  Serial.printf("[SETUP] Saved Wi-Fi SSID='%s', NodeID='%s'. Flushing HTTP 200 before reboot...\n",
    savedSsid.c_str(), savedNodeId.c_str());
  server.sendHeader("Connection", "close");
  server.send(200, "application/json", "{\"success\":true}");
  delay(1500);
  ESP.restart();
}

// --- LOCAL DIRECT WI-FI FALLBACK ENDPOINTS ---
void handleLocalToggle() {
  sendCorsHeaders();
  if (!server.hasArg("plain")) {
    server.send(400, "application/json", "{\"success\":false,\"error\":\"Missing JSON body\"}");
    return;
  }

  DynamicJsonDocument doc(256);
  DeserializationError err = deserializeJson(doc, server.arg("plain"));
  if (err) {
    server.send(400, "application/json", "{\"success\":false,\"error\":\"Invalid JSON\"}");
    return;
  }

  String pinName = doc["pin"] | "";
  int idx = findPinIndex(pinName);
  if (idx < 0) {
    Serial.printf("[LOCAL] Unknown relay pin requested: '%s'\n", pinName.c_str());
    server.send(404, "application/json", "{\"success\":false,\"error\":\"Unknown relay pin\"}");
    return;
  }

  bool nextState = doc.containsKey("state") ? doc["state"].as<bool>() : !pinStates[idx];
  setRelayPin(idx, nextState, "LOCAL", true);

  DynamicJsonDocument resp(256);
  resp["success"] = true;
  resp["pin"] = pins[idx].name;
  resp["state"] = pinStates[idx];
  String out;
  serializeJson(resp, out);
  server.sendHeader("Connection", "close");
  server.send(200, "application/json", out);
}

void handleLocalStatus() {
  sendCorsHeaders();
  DynamicJsonDocument doc(1024);
  doc["success"] = true;
  doc["nodeId"] = savedNodeId;
  doc["macAddress"] = WiFi.macAddress();
  doc["ipAddress"] = isSetupMode ? WiFi.softAPIP().toString() : WiFi.localIP().toString();
  doc["rssi"] = isSetupMode ? 0 : WiFi.RSSI();
  doc["analogA0"] = analogRead(SENSOR_A0);

  JsonObject relays = doc.createNestedObject("relays");
  for (int i = 0; i < numPins; i++) {
    relays[pins[i].name] = pinStates[i];
  }

  String out;
  serializeJson(doc, out);
  server.sendHeader("Connection", "close");
  server.send(200, "application/json", out);
}

// --- CLOUD FIRESTORE REST API V1 POLLING (NON-BLOCKING) ---
void pollDevices() {
  if (WiFi.status() != WL_CONNECTED) return;

  String url;
  bool useFirestoreRest = (savedServerUrl.length() == 0 ||
    savedServerUrl.indexOf("firestore.googleapis.com") >= 0);

  if (useFirestoreRest) {
    String baseUrl = (savedServerUrl.length() > 0)
      ? savedServerUrl
      : buildDefaultFirestoreUrl(savedNodeId);
    if (baseUrl.indexOf("?key=") >= 0 || baseUrl.indexOf("&key=") >= 0) {
      url = baseUrl;
    } else {
      url = baseUrl + (baseUrl.indexOf('?') >= 0 ? "&key=" : "?key=") + savedApiKey;
    }
  } else {
    String customBase = savedServerUrl;
    while (customBase.endsWith("/")) {
      customBase.remove(customBase.length() - 1);
    }
    url = customBase + "/devices?key=" + savedApiKey;
  }

  HTTPClient http;
  http.setTimeout(3000);
  bool begun = url.startsWith("https://")
    ? http.begin(wifiClient, url)
    : http.begin(url);

  if (!begun) {
    Serial.println("[POLL] HTTPClient begin failed");
    return;
  }
  if (firebaseIdToken.length() > 0) {
    http.addHeader("Authorization", "Bearer " + firebaseIdToken);
  }

  int httpCode = http.GET();
  String payload = http.getString();
  if (httpCode == HTTP_CODE_OK) {
    DynamicJsonDocument doc(4096);
    DeserializationError err = deserializeJson(doc, payload);
    if (!err) {
      if (doc.containsKey("fields")) {
        // Firestore REST v1 response:
        // fields.relays.mapValue.fields.<R1..R16>.booleanValue OR fields.<R1..R16>.booleanValue
        JsonObject fields = doc["fields"].as<JsonObject>();
        JsonObject relayMap = fields["relays"]["mapValue"]["fields"].as<JsonObject>();
        bool hasRelayMap = !relayMap.isNull();

        for (int i = 0; i < numPins; i++) {
          const char* pName = pins[i].name;
          if (hasRelayMap && relayMap.containsKey(pName)) {
            JsonObject entry = relayMap[pName].as<JsonObject>();
            if (!entry.isNull() && entry.containsKey("booleanValue")) {
              setRelayPin(i, entry["booleanValue"].as<bool>(), "CLOUD");
            }
          } else if (fields.containsKey(pName)) {
            JsonObject entry = fields[pName].as<JsonObject>();
            if (!entry.isNull() && entry.containsKey("booleanValue")) {
              setRelayPin(i, entry["booleanValue"].as<bool>(), "CLOUD");
            }
          }
        }
      } else if (doc.containsKey("devices") && doc["devices"].is<JsonArray>()) {
        // Custom serverUrl JSON response: { "success": true, "devices": [{"pin": "R1", "state": true}] }
        JsonArray devices = doc["devices"].as<JsonArray>();
        for (JsonObject item : devices) {
          const char* pinName = item["pin"] | "";
          bool state = item["state"] | false;
          int idx = findPinIndex(String(pinName));
          if (idx >= 0) {
            setRelayPin(idx, state, "CLOUD");
          }
        }
      }
    } else {
      Serial.print("[POLL] ArduinoJson v6 parse error: ");
      Serial.println(err.c_str());
    }
  } else {
    Serial.printf("[POLL] Cloud GET FAILED (HTTP %d) — Local /toggle & /status active\n", httpCode);
    if (payload.length() > 0) {
      Serial.println("[POLL] Error Body: " + payload);
    }
  }
  http.end();
}

// --- LIGHTWEIGHT FIREBASE AUTH REST TOKEN HELPER ---
bool authenticateFirebase(bool forceRefresh = false) {
  if (isSetupMode || WiFi.status() != WL_CONNECTED) return false;

  unsigned long now = millis();
  if (!forceRefresh && firebaseIdToken.length() > 0 && (now - tokenObtainedAtMs < TOKEN_REFRESH_MS)) {
    return true;
  }
  if (!forceRefresh && lastAuthAttemptMs > 0 && (now - lastAuthAttemptMs < AUTH_RETRY_BACKOFF_MS)) {
    return firebaseIdToken.length() > 0;
  }
  lastAuthAttemptMs = now;

  String activeKey = savedApiKey.length() > 0 ? savedApiKey : String(FIREBASE_API_KEY);
  String authUrl = String("https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=") + activeKey;

  HTTPClient http;
  http.setTimeout(4000);
  if (!http.begin(wifiClient, authUrl)) {
    Serial.println("[AUTH] HTTPClient begin failed");
    return false;
  }
  http.addHeader("Content-Type", "application/json");
  int httpCode = http.POST("{\"returnSecureToken\":true}");
  String respBody = http.getString();
  http.end();

  if (httpCode == HTTP_CODE_OK) {
    DynamicJsonDocument doc(2048);
    DeserializationError err = deserializeJson(doc, respBody);
    if (!err && doc.containsKey("idToken")) {
      firebaseIdToken = doc["idToken"].as<String>();
      tokenObtainedAtMs = millis();
      Serial.println("[AUTH] Firebase ID token acquired (refresh in 50m)");
      return true;
    }
    Serial.println("[AUTH] Failed to parse idToken response");
    return false;
  }

  Serial.printf("[AUTH] Anonymous signUp returned HTTP %d (continuing with scoped telemetry heartbeat)\n", httpCode);
  if (respBody.length() > 0) {
    Serial.println("[AUTH] Response: " + respBody);
  }
  return false;
}

// --- REAL-TIME CLOUD PRESENCE HEARTBEAT (FIRESTORE REST V1 :commit) ---
void sendHeartbeat() {
  if (isSetupMode || WiFi.status() != WL_CONNECTED) return;

  authenticateFirebase(false);

  String activeKey = savedApiKey.length() > 0 ? savedApiKey : String(FIREBASE_API_KEY);
  String baseUrl = String("https://firestore.googleapis.com/v1/projects/") +
    FIREBASE_PROJECT_ID +
    "/databases/" +
    FIRESTORE_DATABASE_ID +
    "/documents:commit";
  String url = baseUrl + "?key=" + activeKey;

  String docName = String("projects/") +
    FIREBASE_PROJECT_ID +
    "/databases/" +
    FIRESTORE_DATABASE_ID +
    "/documents/devices/" +
    savedNodeId;

  DynamicJsonDocument doc(2048);
  JsonArray writes = doc.createNestedArray("writes");
  JsonObject writeObj = writes.createNestedObject();

  JsonObject currentDoc = writeObj.createNestedObject("currentDocument");
  currentDoc["exists"] = true;

  JsonObject updateObj = writeObj.createNestedObject("update");
  updateObj["name"] = docName;
  JsonObject fields = updateObj.createNestedObject("fields");
  JsonObject localIpField = fields.createNestedObject("localIp");
  localIpField["stringValue"] = WiFi.localIP().toString();
  JsonObject rssiField = fields.createNestedObject("rssi");
  rssiField["integerValue"] = String(WiFi.RSSI());
  JsonObject wifiField = fields.createNestedObject("wifiConnected");
  wifiField["booleanValue"] = true;

  JsonObject updateMask = writeObj.createNestedObject("updateMask");
  JsonArray fieldPaths = updateMask.createNestedArray("fieldPaths");
  fieldPaths.add("localIp");
  fieldPaths.add("rssi");
  fieldPaths.add("wifiConnected");

  JsonArray transforms = writeObj.createNestedArray("updateTransforms");
  JsonObject tsTransform = transforms.createNestedObject();
  tsTransform["fieldPath"] = "lastSeen";
  tsTransform["setToServerValue"] = "REQUEST_TIME";

  String payload;
  serializeJson(doc, payload);

  HTTPClient http;
  http.setTimeout(5000);
  if (!http.begin(wifiClient, url)) {
    Serial.println("[HEARTBEAT] HTTPClient begin failed");
    return;
  }
  http.addHeader("Content-Type", "application/json");
  if (firebaseIdToken.length() > 0) {
    http.addHeader("Authorization", "Bearer " + firebaseIdToken);
  }

  Serial.println("[HEARTBEAT] POST " + baseUrl + "?key=*** -> " + docName);
  int httpCode = http.POST(payload);
  String responseBody = http.getString();
  if (httpCode == 200) {
    Serial.printf("[HEARTBEAT] HTTP 200 OK (Device=%s, IP=%s, RSSI=%d dBm)\n",
      savedNodeId.c_str(), WiFi.localIP().toString().c_str(), WiFi.RSSI());
  } else {
    Serial.printf("[HEARTBEAT] Firestore :commit FAILED (HTTP %d)\n", httpCode);
    Serial.println("[HEARTBEAT] Target Doc: " + docName);
    Serial.println("[HEARTBEAT] Error Body: " + (responseBody.length() > 0 ? responseBody : String("<empty>")));
    if (httpCode == 401) {
      firebaseIdToken = "";
    }
  }
  http.end();
}

void setup() {
  Serial.begin(115200);
  delay(200);
  Serial.println();
  Serial.println("=== MyLoveHome ESP32 Smart Node Booting ===");

  // 1. Initialize all 16 Relay Outputs to OFF cleanly via writeRelay()
  for (int i = 0; i < numPins; i++) {
    pinMode(pins[i].gpio, OUTPUT);
    writeRelay(pins[i].gpio, false);
    pinStates[i] = false;
  }
  Serial.printf("[BOOT] Relay Polarity: %s\n", RELAY_ACTIVE_LOW ? "ACTIVE-LOW (LOW=ON, HIGH=OFF)" : "ACTIVE-HIGH (HIGH=ON, LOW=OFF)");

  // 2. Configure Analog Sensor & Factory Reset Pin
  pinMode(SENSOR_A0, INPUT);
  pinMode(RESET_PIN, INPUT_PULLUP);

  // 3. Load saved Wi-Fi & Firebase credentials from NVS (or DEFAULT_WIFI_SSID fallback)
  loadCredentials();
  Serial.println("[BOOT] Node ID    : " + savedNodeId);
  Serial.println("[BOOT] Project ID : " + String(FIREBASE_PROJECT_ID));
  Serial.println("[BOOT] Database   : " + String(FIRESTORE_DATABASE_ID));
  Serial.println("[BOOT] Target Doc : devices/" + savedNodeId);

  // 4. Attempt STA Wi-Fi connection (20 attempts x 500ms) while monitoring RESET_PIN
  bool connected = false;
  if (savedSsid.length() > 0) {
    WiFi.mode(WIFI_STA);
    WiFi.begin(savedSsid.c_str(), savedPassword.c_str());
    Serial.print("[WiFi] Connecting to ");
    Serial.println(savedSsid);

    for (int attempt = 0; attempt < 20; attempt++) {
      if (WiFi.status() == WL_CONNECTED) {
        connected = true;
        break;
      }
      for (int slice = 0; slice < 50; slice++) {
        checkFactoryResetButton();
        delay(10);
      }
      Serial.print(".");
    }
    Serial.println();
  } else {
    Serial.println("[WiFi] No saved or default Wi-Fi SSID — entering HappyHome-Setup AP mode");
  }

  if (connected) {
    isSetupMode = false;
    wifiClient.setInsecure();
    Serial.printf("[WiFi] Connected! IP=%s, RSSI=%d dBm, MAC=%s\n",
      WiFi.localIP().toString().c_str(), WiFi.RSSI(), WiFi.macAddress().c_str());

    // Expose Local Direct Wi-Fi Fallback endpoints on port 80
    server.on("/", HTTP_GET, handleRoot);
    server.on("/toggle", HTTP_POST, handleLocalToggle);
    server.on("/toggle", HTTP_OPTIONS, handleSetupOptions);
    server.on("/status", HTTP_GET, handleLocalStatus);
    server.on("/status", HTTP_OPTIONS, handleSetupOptions);
    server.onNotFound(handleNotFound);
    server.begin();
    Serial.println("[LAN] Local WebServer listening on port 80 (GET /, GET /status, POST /toggle)");

    // Acquire optional Firebase ID token & send immediate presence heartbeat right after Wi-Fi connects
    authenticateFirebase(true);
    sendHeartbeat();
    lastHeartbeat = millis();
    initialHeartbeatSent = true;
  } else {
    // 5. Fallback to Captive AP Provisioning Mode ("HappyHome-Setup")
    isSetupMode = true;
    WiFi.disconnect(true);
    WiFi.mode(WIFI_AP);
    delay(100);
    IPAddress apIP(192, 168, 4, 1);
    IPAddress netMask(255, 255, 255, 0);
    WiFi.softAPConfig(apIP, apIP, netMask);
    bool apStarted = WiFi.softAP(SETUP_AP_SSID);
    delay(250);
    if (WiFi.softAPIP() != apIP) {
      WiFi.softAPConfig(apIP, apIP, netMask);
    }
    Serial.printf("[SETUP] Captive AP '%s' %s @ %s\n",
      SETUP_AP_SSID, apStarted ? "ACTIVE" : "FAILED", WiFi.softAPIP().toString().c_str());

    server.on("/", HTTP_GET, handleRoot);
    server.on("/config", HTTP_POST, handleSetupConfig);
    server.on("/config", HTTP_OPTIONS, handleSetupOptions);
    server.on("/status", HTTP_GET, handleLocalStatus);
    server.on("/status", HTTP_OPTIONS, handleSetupOptions);
    server.onNotFound(handleNotFound);
    server.begin();
    Serial.println("[SETUP] HTTP Server listening on http://192.168.4.1:80 (GET /, GET /status, POST /config)");
  }
}

void loop() {
  // Monitor GPIO 23 Factory Reset Pin at top of loop (1000ms LOW hold)
  checkFactoryResetButton();

  // Handle incoming HTTP requests (AP /config or STA /toggle & /status)
  server.handleClient();

  if (isSetupMode) {
    delay(2);
    return;
  }

  // Reboot automatically if STA Wi-Fi connection drops
  if (WiFi.status() != WL_CONNECTED) {
    Serial.println("WiFi Link Down. Rebooting...");
    ESP.restart();
  }

  unsigned long now = millis();

  // Non-blocking 20000ms Firestore REST v1 :commit presence heartbeat
  if (!initialHeartbeatSent || (now - lastHeartbeat >= heartbeatInterval)) {
    lastHeartbeat = now;
    initialHeartbeatSent = true;
    sendHeartbeat();
  }

  // Non-blocking 1000ms Firestore REST API v1 polling timer
  if (now - lastPollMs >= POLL_INTERVAL_MS) {
    lastPollMs = now;
    pollDevices();
  }
}
        """.trimIndent()
    }

    /**
     * Generates lightweight ESP8266 NodeMCU Arduino C++ firmware using standard ESP8266 core
     * HTTP/WebServer libraries + ArduinoJson v6 and dynamic Firebase REST v1 polling.
     */
    private fun generateEsp8266ArduinoCpp(
        device: Device,
        endpoints: List<Endpoint>,
        firebaseConfig: ActiveFirebaseConfig,
        defaultWifiSsid: String = "",
        defaultWifiPass: String = "",
        relayActiveLow: Boolean = true,
    ): String {
        val nodeId = sanitizeCString(device.deviceId.ifBlank { "esp8266_node_01" })
        val nodeName = sanitizeCString(device.name.ifBlank { "NodeMCU ESP8266" })
        val fbApiKey = sanitizeCString(firebaseConfig.apiKey)
        val fbAuthDomain = sanitizeCString(firebaseConfig.authDomain)
        val fbProjectId = sanitizeCString(firebaseConfig.projectId)
        val fbStorageBucket = sanitizeCString(firebaseConfig.storageBucket)
        val fbSenderId = sanitizeCString(firebaseConfig.messagingSenderId)
        val fbAppId = sanitizeCString(firebaseConfig.appId)
        val fbDatabaseId = sanitizeCString(firebaseConfig.firestoreDatabaseId)
        val cleanSsid = sanitizeCString(defaultWifiSsid).ifBlank { "<YOUR_WIFI_SSID>" }
        val cleanPass = sanitizeCString(defaultWifiPass).ifBlank { "<YOUR_WIFI_PASSWORD>" }

        val relays = endpoints.filter { it.isRelay }
        val relayList = if (relays.isEmpty()) {
            listOf("D1" to "Primary Relay")
        } else {
            relays.map { normalizeCanonicalPin(it.pin, isEsp32 = false) to sanitizeCString(it.name) }
        }
        val pinMapEntries = relayList.joinToString(",\n") { (pin, _) ->
            val cppPin = pin.takeIf { it.startsWith("D") } ?: resolveGpioNumber(BoardType.ESP8266, pin).toString()
            "  { \"$pin\", $cppPin }"
        }
        val mappingComments = relayList.joinToString("\n") { (pin, name) ->
            "// $pin -> $name"
        }

        return """
// ============================================================================
// MyLoveHome — NodeMCU ESP8266 Firmware (Arduino IDE + ArduinoJson v6)
// Node Name : $nodeName
// Node ID   : $nodeId
// Project   : $fbProjectId (dynamically resolved from Android Studio Firebase)
// ============================================================================
#include <ESP8266WiFi.h>
#include <ESP8266HTTPClient.h>
#include <WiFiClientSecure.h>
#include <ArduinoJson.h>
#include <ESP8266WebServer.h>
#include <EEPROM.h>

// --- ACTIVE FIREBASE PROJECT CONFIGURATION (DYNAMIC FROM GOOGLE-SERVICES) ---
#define FIREBASE_API_KEY "$fbApiKey"
#define FIREBASE_AUTH_DOMAIN "$fbAuthDomain"
#define FIREBASE_PROJECT_ID "$fbProjectId"
#define FIREBASE_STORAGE_BUCKET "$fbStorageBucket"
#define FIREBASE_MESSAGING_SENDER_ID "$fbSenderId"
#define FIREBASE_APP_ID "$fbAppId"
#define FIRESTORE_DATABASE_ID "$fbDatabaseId"
#define DEFAULT_NODE_ID "$nodeId"
#define DEFAULT_WIFI_SSID "$cleanSsid"
#define DEFAULT_WIFI_PASS "$cleanPass"
#define SETUP_AP_SSID "$SETUP_AP_SSID"
#define RELAY_ACTIVE_LOW ${if (relayActiveLow) "true" else "false"}

#define D0 16
#define D1 5
#define D2 4
#define D3 0
#define D4 2
#define D5 14
#define D6 12
#define D7 13
#define D8 15

$mappingComments

String savedSsid = "";
String savedPass = "";
bool isSetupMode = false;

struct PinMap { const char* name; int gpio; };
PinMap pins[] = {
$pinMapEntries
};
const int numPins = sizeof(pins) / sizeof(pins[0]);
bool pinStates[16] = { false };

ESP8266WebServer server(80);
WiFiClientSecure wifiClient;
String firebaseIdToken = "";
unsigned long tokenObtainedAtMs = 0;
unsigned long lastAuthAttemptMs = 0;
unsigned long lastPollMs = 0;
unsigned long lastHeartbeat = 0;
const unsigned long heartbeatInterval = 20000;
bool initialHeartbeatSent = false;

void loadWifiFromEeprom() {
  EEPROM.begin(128);
  char ssidBuf[65] = {0};
  char passBuf[65] = {0};
  for (int i = 0; i < 64; i++) {
    byte b = EEPROM.read(i);
    ssidBuf[i] = (b == 0xFF) ? 0 : (char)b;
  }
  for (int i = 0; i < 64; i++) {
    byte b = EEPROM.read(64 + i);
    passBuf[i] = (b == 0xFF) ? 0 : (char)b;
  }
  savedSsid = String(ssidBuf);
  savedPass = String(passBuf);
  if (savedSsid.length() == 0 && String(DEFAULT_WIFI_SSID) != "<YOUR_WIFI_SSID>") {
    savedSsid = String(DEFAULT_WIFI_SSID);
    savedPass = String(DEFAULT_WIFI_PASS);
  }
}

void saveWifiToEeprom(const String& ssid, const String& pass) {
  EEPROM.begin(128);
  for (int i = 0; i < 64; i++) EEPROM.write(i, i < (int)ssid.length() ? ssid[i] : 0);
  for (int i = 0; i < 64; i++) EEPROM.write(64 + i, i < (int)pass.length() ? pass[i] : 0);
  EEPROM.commit();
}

void sendCors() {
  server.sendHeader("Access-Control-Allow-Origin", "*");
  server.sendHeader("Access-Control-Allow-Headers", "*");
  server.sendHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
}

void handleOptions() {
  sendCors();
  server.sendHeader("Connection", "close");
  server.send(204);
}

void handleRoot() {
  sendCors();
  String ipStr = isSetupMode ? WiFi.softAPIP().toString() : WiFi.localIP().toString();
  server.sendHeader("Connection", "close");
  server.send(200, "application/json",
    "{\"status\":\"ready\",\"ap\":\"" + String(SETUP_AP_SSID) + "\",\"board\":\"ESP8266\",\"ip\":\"" + ipStr + "\"}");
}

void handleSetupConfig() {
  sendCors();
  DynamicJsonDocument doc(1024);
  if (deserializeJson(doc, server.arg("plain"))) {
    server.sendHeader("Connection", "close");
    server.send(400, "application/json", "{\"success\":false,\"error\":\"Invalid JSON\"}");
    return;
  }
  String ssid = doc["ssid"] | "";
  String pass = doc["password"] | "";
  if (ssid.length() == 0) {
    server.sendHeader("Connection", "close");
    server.send(400, "application/json", "{\"success\":false,\"error\":\"SSID is required\"}");
    return;
  }
  saveWifiToEeprom(ssid, pass);
  Serial.printf("[SETUP] Saved Wi-Fi SSID='%s'. Flushing HTTP 200 before reboot...\n", ssid.c_str());
  server.sendHeader("Connection", "close");
  server.send(200, "application/json", "{\"success\":true}");
  delay(1500);
  ESP.restart();
}

void writeRelay(int gpio, bool turnOn) {
  if (RELAY_ACTIVE_LOW) {
    digitalWrite(gpio, turnOn ? LOW : HIGH);
  } else {
    digitalWrite(gpio, turnOn ? HIGH : LOW);
  }
}

void setRelayPin(int idx, bool state, const char* source = "CLOUD", bool forceLog = false) {
  if (idx < 0 || idx >= numPins) return;
  bool changed = (pinStates[idx] != state);
  pinStates[idx] = state;
  writeRelay(pins[idx].gpio, state);
  if (changed || forceLog) {
    const char* level = RELAY_ACTIVE_LOW ? (state ? "LOW" : "HIGH") : (state ? "HIGH" : "LOW");
    Serial.printf("[RELAY][%s] %s (GPIO %d) -> %s (Pin=%s)\n",
      source, pins[idx].name, pins[idx].gpio, state ? "ON" : "OFF", level);
  }
}

void handleToggle() {
  sendCors();
  DynamicJsonDocument doc(256);
  if (deserializeJson(doc, server.arg("plain"))) {
    server.send(400, "application/json", "{\"success\":false}");
    return;
  }
  String pinName = doc["pin"] | "";
  for (int i = 0; i < numPins; i++) {
    if (pinName.equalsIgnoreCase(pins[i].name)) {
      bool st = doc.containsKey("state") ? doc["state"].as<bool>() : !pinStates[i];
      setRelayPin(i, st, "LOCAL", true);
      server.sendHeader("Connection", "close");
      server.send(200, "application/json", "{\"success\":true,\"pin\":\"" + String(pins[i].name) + "\",\"state\":" + String(st ? "true" : "false") + "}");
      return;
    }
  }
  server.send(404, "application/json", "{\"success\":false}");
}

void handleStatus() {
  sendCors();
  DynamicJsonDocument doc(1024);
  doc["success"] = true;
  doc["nodeId"] = DEFAULT_NODE_ID;
  doc["macAddress"] = WiFi.macAddress();
  doc["ipAddress"] = isSetupMode ? WiFi.softAPIP().toString() : WiFi.localIP().toString();
  doc["rssi"] = isSetupMode ? 0 : WiFi.RSSI();
  doc["analogA0"] = analogRead(A0);
  JsonObject relays = doc.createNestedObject("relays");
  for (int i = 0; i < numPins; i++) relays[pins[i].name] = pinStates[i];
  String out;
  serializeJson(doc, out);
  server.sendHeader("Connection", "close");
  server.send(200, "application/json", out);
}

bool authenticateFirebase(bool forceRefresh = false) {
  if (WiFi.status() != WL_CONNECTED) return false;
  unsigned long now = millis();
  if (!forceRefresh && firebaseIdToken.length() > 0 && (now - tokenObtainedAtMs < 3000000UL)) return true;
  if (!forceRefresh && lastAuthAttemptMs > 0 && (now - lastAuthAttemptMs < 300000UL)) return firebaseIdToken.length() > 0;
  lastAuthAttemptMs = now;

  String authUrl = String("https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=") + FIREBASE_API_KEY;
  HTTPClient http;
  if (!http.begin(wifiClient, authUrl)) return false;
  http.addHeader("Content-Type", "application/json");
  int code = http.POST("{\"returnSecureToken\":true}");
  String body = http.getString();
  http.end();
  if (code == HTTP_CODE_OK) {
    DynamicJsonDocument doc(2048);
    if (!deserializeJson(doc, body) && doc.containsKey("idToken")) {
      firebaseIdToken = doc["idToken"].as<String>();
      tokenObtainedAtMs = millis();
      Serial.println("[AUTH] Firebase ID token acquired");
      return true;
    }
  } else {
    Serial.printf("[AUTH] Anonymous signUp HTTP %d (continuing with scoped telemetry heartbeat)\n", code);
  }
  return false;
}

void sendHeartbeat() {
  if (WiFi.status() != WL_CONNECTED) return;
  authenticateFirebase(false);

  String baseUrl = String("https://firestore.googleapis.com/v1/projects/") + FIREBASE_PROJECT_ID +
    "/databases/" + FIRESTORE_DATABASE_ID + "/documents:commit";
  String url = baseUrl + "?key=" + FIREBASE_API_KEY;
  String docName = String("projects/") + FIREBASE_PROJECT_ID +
    "/databases/" + FIRESTORE_DATABASE_ID + "/documents/devices/" + DEFAULT_NODE_ID;

  DynamicJsonDocument doc(2048);
  JsonArray writes = doc.createNestedArray("writes");
  JsonObject writeObj = writes.createNestedObject();
  JsonObject currentDoc = writeObj.createNestedObject("currentDocument");
  currentDoc["exists"] = true;

  JsonObject updateObj = writeObj.createNestedObject("update");
  updateObj["name"] = docName;
  JsonObject fields = updateObj.createNestedObject("fields");
  fields.createNestedObject("localIp")["stringValue"] = WiFi.localIP().toString();
  fields.createNestedObject("rssi")["integerValue"] = String(WiFi.RSSI());
  fields.createNestedObject("wifiConnected")["booleanValue"] = true;

  JsonObject updateMask = writeObj.createNestedObject("updateMask");
  JsonArray fieldPaths = updateMask.createNestedArray("fieldPaths");
  fieldPaths.add("localIp");
  fieldPaths.add("rssi");
  fieldPaths.add("wifiConnected");

  JsonArray transforms = writeObj.createNestedArray("updateTransforms");
  JsonObject tsTransform = transforms.createNestedObject();
  tsTransform["fieldPath"] = "lastSeen";
  tsTransform["setToServerValue"] = "REQUEST_TIME";

  String payload;
  serializeJson(doc, payload);

  HTTPClient http;
  if (!http.begin(wifiClient, url)) {
    Serial.println("[HEARTBEAT] HTTPClient begin failed");
    return;
  }
  http.addHeader("Content-Type", "application/json");
  if (firebaseIdToken.length() > 0) {
    http.addHeader("Authorization", "Bearer " + firebaseIdToken);
  }
  Serial.println("[HEARTBEAT] POST " + baseUrl + "?key=*** -> " + docName);
  int code = http.POST(payload);
  String resp = http.getString();
  if (code == 200) {
    Serial.printf("[HEARTBEAT] HTTP 200 OK (Device=%s, IP=%s, RSSI=%d dBm)\n",
      DEFAULT_NODE_ID, WiFi.localIP().toString().c_str(), WiFi.RSSI());
  } else {
    Serial.printf("[HEARTBEAT] Firestore :commit FAILED (HTTP %d): %s\n", code, resp.c_str());
    if (code == 401) firebaseIdToken = "";
  }
  http.end();
}

void pollDevices() {
  if (WiFi.status() != WL_CONNECTED) return;
  String url = String("https://firestore.googleapis.com/v1/projects/") + FIREBASE_PROJECT_ID +
    "/databases/" + FIRESTORE_DATABASE_ID + "/documents/devices/" + DEFAULT_NODE_ID + "?key=" + FIREBASE_API_KEY;
  HTTPClient http;
  http.begin(wifiClient, url);
  if (firebaseIdToken.length() > 0) {
    http.addHeader("Authorization", "Bearer " + firebaseIdToken);
  }
  int httpCode = http.GET();
  String payload = http.getString();
  if (httpCode == HTTP_CODE_OK) {
    DynamicJsonDocument doc(2048);
    if (!deserializeJson(doc, payload) && doc.containsKey("fields")) {
      JsonObject fields = doc["fields"].as<JsonObject>();
      JsonObject relayMap = fields["relays"]["mapValue"]["fields"].as<JsonObject>();
      bool hasRelayMap = !relayMap.isNull();
      for (int i = 0; i < numPins; i++) {
        const char* pName = pins[i].name;
        if (hasRelayMap && relayMap.containsKey(pName)) {
          JsonObject entry = relayMap[pName].as<JsonObject>();
          if (!entry.isNull() && entry.containsKey("booleanValue")) {
            setRelayPin(i, entry["booleanValue"].as<bool>(), "CLOUD");
          }
        } else if (fields.containsKey(pName)) {
          JsonObject entry = fields[pName].as<JsonObject>();
          if (!entry.isNull() && entry.containsKey("booleanValue")) {
            setRelayPin(i, entry["booleanValue"].as<bool>(), "CLOUD");
          }
        }
      }
    }
  } else {
    Serial.printf("[POLL] Cloud GET FAILED (HTTP %d): %s\n", httpCode, payload.c_str());
  }
  http.end();
}

void setup() {
  Serial.begin(115200);
  delay(200);
  Serial.println("\n=== MyLoveHome ESP8266 Node Booting ===");
  Serial.println("[BOOT] Target Doc: devices/" + String(DEFAULT_NODE_ID));
  for (int i = 0; i < numPins; i++) {
    pinMode(pins[i].gpio, OUTPUT);
    writeRelay(pins[i].gpio, false);
    pinStates[i] = false;
  }

  loadWifiFromEeprom();
  bool connected = false;
  if (savedSsid.length() > 0) {
    WiFi.mode(WIFI_STA);
    WiFi.begin(savedSsid.c_str(), savedPass.c_str());
    Serial.print("[WiFi] Connecting to ");
    Serial.println(savedSsid);
    int tries = 0;
    while (WiFi.status() != WL_CONNECTED && tries < 30) {
      delay(500);
      Serial.print(".");
      tries++;
    }
    Serial.println();
    connected = (WiFi.status() == WL_CONNECTED);
  }

  if (connected) {
    isSetupMode = false;
    wifiClient.setInsecure();
    server.on("/", HTTP_GET, handleRoot);
    server.on("/toggle", HTTP_POST, handleToggle);
    server.on("/toggle", HTTP_OPTIONS, handleOptions);
    server.on("/status", HTTP_GET, handleStatus);
    server.on("/status", HTTP_OPTIONS, handleOptions);
    server.onNotFound([]() { sendCors(); server.sendHeader("Connection", "close"); server.send(404, "application/json", "{\"success\":false}"); });
    server.begin();
    Serial.printf("[WiFi] Connected! IP=%s, RSSI=%d dBm\n", WiFi.localIP().toString().c_str(), WiFi.RSSI());
    authenticateFirebase(true);
    sendHeartbeat();
    lastHeartbeat = millis();
    initialHeartbeatSent = true;
  } else {
    isSetupMode = true;
    WiFi.disconnect(true);
    WiFi.mode(WIFI_AP);
    delay(100);
    IPAddress apIP(192, 168, 4, 1);
    IPAddress netMask(255, 255, 255, 0);
    WiFi.softAPConfig(apIP, apIP, netMask);
    bool apOk = WiFi.softAP(SETUP_AP_SSID);
    delay(250);
    if (WiFi.softAPIP() != apIP) {
      WiFi.softAPConfig(apIP, apIP, netMask);
    }
    server.on("/", HTTP_GET, handleRoot);
    server.on("/config", HTTP_POST, handleSetupConfig);
    server.on("/config", HTTP_OPTIONS, handleOptions);
    server.on("/status", HTTP_GET, handleStatus);
    server.on("/status", HTTP_OPTIONS, handleOptions);
    server.onNotFound([]() { sendCors(); server.sendHeader("Connection", "close"); server.send(404, "application/json", "{\"success\":false}"); });
    server.begin();
    Serial.printf("[SETUP] SoftAP '%s' %s @ %s\n", SETUP_AP_SSID, apOk ? "READY" : "FAILED", WiFi.softAPIP().toString().c_str());
    Serial.println("[SETUP] HTTP Server listening on http://192.168.4.1:80 (GET /, GET /status, POST /config)");
  }
}

void loop() {
  server.handleClient();
  if (isSetupMode) {
    yield();
    return;
  }
  unsigned long now = millis();
  if (WiFi.status() == WL_CONNECTED && (!initialHeartbeatSent || (now - lastHeartbeat >= heartbeatInterval))) {
    lastHeartbeat = now;
    initialHeartbeatSent = true;
    sendHeartbeat();
  }
  if (now - lastPollMs >= 1000) {
    lastPollMs = now;
    pollDevices();
  }
}
        """.trimIndent()
    }

    private fun generateMicroPython(
        device: Device,
        board: BoardType,
        endpoints: List<Endpoint>,
        firebaseConfig: ActiveFirebaseConfig,
        defaultWifiSsid: String = "",
        defaultWifiPass: String = "",
        relayActiveLow: Boolean = true,
    ): String {
        val nodeId = sanitizeCString(device.deviceId.ifBlank { "node_01" })
        val nodeName = sanitizeCString(device.name.ifBlank { "MyLoveHome Node" })
        val fbApiKey = sanitizeCString(firebaseConfig.apiKey)
        val fbAuthDomain = sanitizeCString(firebaseConfig.authDomain)
        val fbProjectId = sanitizeCString(firebaseConfig.projectId)
        val fbStorageBucket = sanitizeCString(firebaseConfig.storageBucket)
        val fbSenderId = sanitizeCString(firebaseConfig.messagingSenderId)
        val fbAppId = sanitizeCString(firebaseConfig.appId)
        val fbDatabaseId = sanitizeCString(firebaseConfig.firestoreDatabaseId)
        val cleanSsid = sanitizeCString(defaultWifiSsid).ifBlank { "<YOUR_WIFI_SSID>" }
        val cleanPass = sanitizeCString(defaultWifiPass).ifBlank { "<YOUR_WIFI_PASSWORD>" }
        val offVal = if (relayActiveLow) 1 else 0

        val pinDefs = if (board == BoardType.ESP32) {
            val entries = esp32RelayPins.joinToString(",\n") { opt ->
                "    '${opt.pinCode}': {'pin': Pin(${opt.gpioNumber}, Pin.OUT, value=$offVal), 'state': False}"
            }
            "relays = {\n$entries\n}"
        } else {
            val relays = endpoints.filter { it.isRelay }
            val items = if (relays.isEmpty()) listOf("D1" to 5) else relays.map {
                normalizeCanonicalPin(it.pin, isEsp32 = false) to resolveGpioNumber(BoardType.ESP8266, it.pin)
            }
            val entries = items.joinToString(",\n") { (p, gpio) ->
                "    '$p': {'pin': Pin($gpio, Pin.OUT, value=$offVal), 'state': False}"
            }
            "relays = {\n$entries\n}"
        }

        val adcSetup = if (board == BoardType.ESP32) {
            "adc = ADC(Pin($SENSOR_A0_GPIO))\nadc.atten(ADC.ATTN_11DB)  # VP Pin / ADC1_CH0"
        } else {
            "adc = ADC(0)  # NodeMCU A0"
        }

        return """
# ============================================================================
# MyLoveHome — ${board.displayName} MicroPython Firmware
# Node Name : $nodeName
# Node ID   : $nodeId
# Project   : $fbProjectId (dynamically resolved from Android Studio Firebase)
# ============================================================================
import network
import uasyncio as asyncio
import ujson
import urequests
from machine import Pin, ADC

WIFI_SSID = "$cleanSsid"
WIFI_PASSWORD = "$cleanPass"
RELAY_ACTIVE_LOW = ${if (relayActiveLow) "True" else "False"}

FIREBASE_CONFIG = {
    "apiKey": "$fbApiKey",
    "authDomain": "$fbAuthDomain",
    "projectId": "$fbProjectId",
    "storageBucket": "$fbStorageBucket",
    "messagingSenderId": "$fbSenderId",
    "appId": "$fbAppId",
    "databaseId": "$fbDatabaseId",
}
NODE_ID = "$nodeId"

# Relay Pin Map (${if (relayActiveLow) "Active-LOW: 0=ON, 1=OFF" else "Active-HIGH: 1=ON, 0=OFF"})
$pinDefs
$adcSetup
wlan = network.WLAN(network.STA_IF)

def write_relay(pin_obj, turn_on):
    if RELAY_ACTIVE_LOW:
        pin_obj.value(0 if turn_on else 1)
    else:
        pin_obj.value(1 if turn_on else 0)

async def send_heartbeat():
    commit_url = "https://firestore.googleapis.com/v1/projects/{}/databases/{}/documents:commit?key={}".format(
        FIREBASE_CONFIG["projectId"], FIREBASE_CONFIG["databaseId"], FIREBASE_CONFIG["apiKey"]
    )
    doc_name = "projects/{}/databases/{}/documents/devices/{}".format(
        FIREBASE_CONFIG["projectId"], FIREBASE_CONFIG["databaseId"], NODE_ID
    )
    while True:
        if wlan.isconnected():
            try:
                body = {
                    "writes": [{
                        "currentDocument": {"exists": True},
                        "update": {
                            "name": doc_name,
                            "fields": {
                                "localIp": {"stringValue": wlan.ifconfig()[0]},
                                "rssi": {"integerValue": str(wlan.status("rssi"))},
                                "wifiConnected": {"booleanValue": True},
                            },
                        },
                        "updateMask": {"fieldPaths": ["localIp", "rssi", "wifiConnected"]},
                        "updateTransforms": [{"fieldPath": "lastSeen", "setToServerValue": "REQUEST_TIME"}],
                    }]
                }
                res = urequests.post(commit_url, data=ujson.dumps(body), headers={"Content-Type": "application/json"})
                print("[HEARTBEAT] HTTP", res.status_code, res.text if res.status_code != 200 else "OK")
                res.close()
            except Exception as exc:
                print("[HEARTBEAT] Error:", exc)
        await asyncio.sleep(20)

async def poll_firestore():
    url = "https://firestore.googleapis.com/v1/projects/{}/databases/{}/documents/devices/{}?key={}".format(
        FIREBASE_CONFIG["projectId"], FIREBASE_CONFIG["databaseId"], NODE_ID, FIREBASE_CONFIG["apiKey"]
    )
    while True:
        if wlan.isconnected():
            try:
                res = urequests.get(url)
                if res.status_code == 200:
                    data = ujson.loads(res.text)
                    fields = data.get("fields", {})
                    relay_fields = fields.get("relays", {}).get("mapValue", {}).get("fields", fields)
                    for k, item in relays.items():
                        if k in relay_fields and "booleanValue" in relay_fields[k]:
                            st = bool(relay_fields[k]["booleanValue"])
                            item["state"] = st
                            write_relay(item["pin"], st)
                else:
                    print("[POLL] HTTP", res.status_code, res.text)
                res.close()
            except Exception as exc:
                print("Poll error:", exc)
        await asyncio.sleep(1)

async def main():
    wlan.active(True)
    wlan.connect(WIFI_SSID, WIFI_PASSWORD)
    while not wlan.isconnected():
        await asyncio.sleep_ms(400)
    print("Connected:", wlan.ifconfig()[0])
    asyncio.create_task(send_heartbeat())
    await poll_firestore()

asyncio.run(main())
        """.trimIndent()
    }

    private fun resolveGpioNumber(board: BoardType, pinCode: String): Int {
        val upper = pinCode.trim().uppercase(Locale.US)
        if (board == BoardType.ESP8266) {
            return when (upper) {
                "D0" -> 16
                "D1" -> 5
                "D2" -> 4
                "D3" -> 0
                "D4" -> 2
                "D5" -> 14
                "D6" -> 12
                "D7" -> 13
                "D8" -> 15
                "A0" -> 0
                else -> extractGpioNum(upper) ?: 5
            }
        }
        esp32RelayPins.firstOrNull { it.pinCode == upper }?.let { return it.gpioNumber }
        if (upper == "A0") return SENSOR_A0_GPIO
        return extractGpioNum(upper) ?: 13
    }

    private fun extractGpioNum(pinCode: String): Int? {
        return Regex("\\d+").find(pinCode)?.value?.toIntOrNull()
    }

    private fun sanitizeCString(raw: String): String {
        return raw.replace("\"", "").replace("\\", "").replace("\n", " ").replace("\r", " ").trim()
    }
}
