package com.example.firmware

import com.example.data.firebase.ActiveFirebaseConfig
import com.example.data.firebase.FirebaseConfigProvider
import com.example.data.firebase.FirebaseConfigResult
import com.example.data.model.Device
import com.example.data.model.Endpoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirmwareGeneratorTest {

    private val primaryTestConfig = ActiveFirebaseConfig(
        apiKey = "test-runtime-api-key-alpha",
        projectId = "test-studio-project-alpha",
        authDomain = "test-studio-project-alpha.firebaseapp.com",
        storageBucket = "test-studio-project-alpha.firebasestorage.app",
        messagingSenderId = "100000000001",
        appId = "1:100000000001:android:abcdef1234567890",
        firestoreDatabaseId = "(default)",
    )

    private val alternateTestConfig = ActiveFirebaseConfig(
        apiKey = "test-runtime-api-key-beta",
        projectId = "test-studio-project-beta",
        authDomain = "test-studio-project-beta.firebaseapp.com",
        storageBucket = "test-studio-project-beta.firebasestorage.app",
        messagingSenderId = "200000000002",
        appId = "1:200000000002:android:fedcba0987654321",
        firestoreDatabaseId = "custom-home-db",
    )

    @Test
    fun esp32ArduinoFirmware_dynamicallyInjectsConfigAndPreservesWhitelistAndPins() {
        val device = Device(
            deviceId = "node_esp32_1",
            name = "ESP32 Kitchen Hub",
            macAddress = "11:22:33:44:55:66",
            boardType = Device.BOARD_ESP32,
            status = Device.STATUS_ONLINE,
        )
        val endpoints = listOf(
            Endpoint(
                endpointId = "ep1",
                deviceId = device.deviceId,
                name = "Kitchen Light",
                type = Endpoint.TYPE_RELAY,
                pin = "R1",
            ),
            Endpoint(
                endpointId = "ep2",
                deviceId = device.deviceId,
                name = "Exhaust Fan",
                type = Endpoint.TYPE_RELAY,
                pin = "GPIO4",
            ),
            Endpoint(
                endpointId = "ep3",
                deviceId = device.deviceId,
                name = "Voltage Sensor",
                type = Endpoint.TYPE_ANALOG_SENSOR,
                pin = "A0",
            ),
        )

        val cpp = FirmwareGenerator.generateFirmware(
            device = device,
            endpoints = endpoints,
            language = FirmwareLanguage.ARDUINO_CPP,
            firebaseConfig = primaryTestConfig,
            defaultWifiSsid = "MyHome24G",
            defaultWifiPass = "SuperSecret24",
        )

        // 1. Strict 6-library whitelist check (exact includes, zero forbidden libraries)
        val includeLines = cpp.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("#include") }
            .toList()
        assertEquals(
            listOf(
                "#include <WiFi.h>",
                "#include <HTTPClient.h>",
                "#include <WiFiClientSecure.h>",
                "#include <ArduinoJson.h>",
                "#include <WebServer.h>",
                "#include <Preferences.h>",
            ),
            includeLines,
        )
        assertFalse(cpp.contains("Firebase_ESP_Client.h"))
        assertFalse(cpp.contains("ESPAsyncWebServer.h"))
        assertFalse(cpp.contains("AsyncTCP.h"))
        assertFalse(cpp.contains("PubSubClient.h"))

        // 2. ArduinoJson v6 syntax only (DynamicJsonDocument >= 2048 for heartbeat, never v7 JsonDocument)
        assertTrue(cpp.contains("DynamicJsonDocument doc(2048);"))
        assertFalse(Regex("""\bJsonDocument\s+\w+""").containsMatchIn(cpp))

        // 3. Dynamic Firebase config & optional default Wi-Fi fallback injected verbatim
        assertTrue(cpp.contains("""#define FIREBASE_API_KEY "${primaryTestConfig.apiKey}""""))
        assertTrue(cpp.contains("""#define FIREBASE_AUTH_DOMAIN "${primaryTestConfig.authDomain}""""))
        assertTrue(cpp.contains("""#define FIREBASE_PROJECT_ID "${primaryTestConfig.projectId}""""))
        assertTrue(cpp.contains("""#define FIREBASE_STORAGE_BUCKET "${primaryTestConfig.storageBucket}""""))
        assertTrue(cpp.contains("""#define FIREBASE_MESSAGING_SENDER_ID "${primaryTestConfig.messagingSenderId}""""))
        assertTrue(cpp.contains("""#define FIREBASE_APP_ID "${primaryTestConfig.appId}""""))
        assertTrue(cpp.contains("""#define FIRESTORE_DATABASE_ID "${primaryTestConfig.firestoreDatabaseId}""""))
        assertTrue(cpp.contains("""#define DEFAULT_WIFI_SSID "MyHome24G""""))
        assertTrue(cpp.contains("""#define DEFAULT_WIFI_PASS "SuperSecret24""""))
        assertTrue(cpp.contains("strlen(DEFAULT_WIFI_SSID) > 0"))

        val switchedCpp = FirmwareGenerator.generateFirmware(
            device = device,
            endpoints = endpoints,
            language = FirmwareLanguage.ARDUINO_CPP,
            firebaseConfig = alternateTestConfig,
        )
        assertTrue(switchedCpp.contains("""#define FIREBASE_PROJECT_ID "${alternateTestConfig.projectId}""""))
        assertTrue(switchedCpp.contains("""#define FIREBASE_API_KEY "${alternateTestConfig.apiKey}""""))
        assertTrue(switchedCpp.contains("""#define FIRESTORE_DATABASE_ID "${alternateTestConfig.firestoreDatabaseId}""""))
        assertFalse(switchedCpp.contains(primaryTestConfig.projectId))

        // 4. All 16 exact safe ESP32 relay pins + SENSOR_A0 (36) + RESET_PIN (23) + Active-Low OFF
        val expectedPins = listOf(
            "const int PIN_R1  = 13;",
            "const int PIN_R2  = 12;",
            "const int PIN_R3  = 14;",
            "const int PIN_R4  = 27;",
            "const int PIN_R5  = 26;",
            "const int PIN_R6  = 25;",
            "const int PIN_R7  = 33;",
            "const int PIN_R8  = 32;",
            "const int PIN_R9  = 19;",
            "const int PIN_R10 = 18;",
            "const int PIN_R11 = 5;",
            "const int PIN_R12 = 17;",
            "const int PIN_R13 = 16;",
            "const int PIN_R14 = 4;",
            "const int PIN_R15 = 2;",
            "const int PIN_R16 = 15;",
            "const int SENSOR_A0 = 36;",
            "const int RESET_PIN = 23;",
        )
        expectedPins.forEach { line ->
            assertTrue("Missing expected pin definition: $line", cpp.contains(line))
        }
        assertTrue(cpp.contains("#define RELAY_ACTIVE_LOW true"))
        assertTrue(cpp.contains("void writeRelay(int gpio, bool turnOn)"))
        assertTrue(cpp.contains("pinMode(RESET_PIN, INPUT_PULLUP);"))
        assertTrue(cpp.contains("writeRelay(pins[i].gpio, false);"))
        assertTrue(cpp.contains("analogRead(SENSOR_A0)"))

        val activeHighCpp = FirmwareGenerator.generateFirmware(
            device = device,
            endpoints = endpoints,
            language = FirmwareLanguage.ARDUINO_CPP,
            firebaseConfig = primaryTestConfig,
            relayActiveLow = false,
        )
        assertTrue(activeHighCpp.contains("#define RELAY_ACTIVE_LOW false"))

        // 5. Exact devices/{deviceId} path (NOT nodes/{id}), Auth helper, Heartbeat, and Serial diagnostics
        assertTrue(cpp.contains("\"/documents/devices/\""))
        assertTrue(
            primaryTestConfig.defaultFirestoreNodeUrl(device.deviceId)
                .endsWith("/documents/devices/${device.deviceId}")
        )
        assertTrue(cpp.contains("bool authenticateFirebase("))
        assertTrue(cpp.contains("identitytoolkit.googleapis.com/v1/accounts:signUp?key="))
        assertTrue(cpp.contains("""http.addHeader("Authorization", "Bearer " + firebaseIdToken);"""))
        assertTrue(cpp.contains("""#define SETUP_AP_SSID "HappyHome-Setup""""))
        assertTrue(cpp.contains("""preferences.begin("iot-settings""""))
        assertTrue(cpp.contains("preferences.clear();"))
        assertTrue(cpp.contains("wifiClient.setInsecure();"))
        assertTrue(cpp.contains("Access-Control-Allow-Origin"))
        assertTrue(cpp.contains("""server.sendHeader("Connection", "close");"""))
        assertTrue(cpp.contains("delay(1500);"))
        assertTrue(cpp.contains("[RELAY][%s] %s (GPIO %d) -> %s (Pin=%s)"))
        assertTrue(cpp.contains("[POLL] Cloud GET FAILED"))
        assertTrue(cpp.contains("[POLL] Error Body: "))
        assertTrue(cpp.contains("""server.on("/config", HTTP_POST, handleSetupConfig);"""))
        assertTrue(cpp.contains("""server.on("/config", HTTP_OPTIONS, handleSetupOptions);"""))
        assertTrue(cpp.contains("""server.on("/toggle", HTTP_POST, handleLocalToggle);"""))
        assertTrue(cpp.contains("""server.on("/status", HTTP_GET, handleLocalStatus);"""))
        assertTrue(cpp.contains("server.handleClient();"))
        assertTrue(cpp.contains("POLL_INTERVAL_MS = 1000"))
        assertTrue(cpp.contains("const unsigned long heartbeatInterval = 20000;"))
        assertTrue(cpp.contains("void sendHeartbeat()"))
        assertTrue(cpp.contains("/documents:commit"))
        assertTrue(cpp.contains("?key=***"))
        assertTrue(cpp.contains("[HEARTBEAT] Error Body:"))
        assertTrue(cpp.contains("""writeObj.createNestedObject("currentDocument")"""))
        assertTrue(cpp.contains("""writeObj.createNestedObject("updateMask")"""))
        assertTrue(cpp.contains("""writeObj.createNestedArray("updateTransforms")"""))
        assertTrue(cpp.contains("""tsTransform["fieldPath"] = "lastSeen";"""))
        assertTrue(cpp.contains("""tsTransform["setToServerValue"] = "REQUEST_TIME";"""))
        assertTrue(cpp.contains("""fields.createNestedObject("localIp")"""))
        assertTrue(cpp.contains("""fields.createNestedObject("rssi")"""))
        assertTrue(cpp.contains("""fields.createNestedObject("wifiConnected")"""))
        assertTrue(cpp.contains("ESP.restart();"))
        assertTrue(cpp.contains("// R1 (GPIO 13) -> Kitchen Light"))
        assertTrue(cpp.contains("// R14 (GPIO 4) -> Exhaust Fan"))
        assertFalse(cpp.contains("NTPClient.h"))
        assertFalse(cpp.contains("time.h"))
    }

    @Test
    fun esp8266ArduinoAndMicroPythonFirmware_injectDynamicFirebaseConfig() {
        val device = Device(
            deviceId = "node_esp8266_1",
            name = "Living Room NodeMCU",
            macAddress = "AA:BB:CC:DD:EE:01",
            boardType = Device.BOARD_ESP8266,
            status = Device.STATUS_ONLINE,
        )
        val endpoints = listOf(
            Endpoint(
                endpointId = "ep1",
                deviceId = device.deviceId,
                name = "Ceiling Fan",
                type = Endpoint.TYPE_RELAY,
                pin = "D1",
            ),
            Endpoint(
                endpointId = "ep2",
                deviceId = device.deviceId,
                name = "Voltage Check",
                type = Endpoint.TYPE_ANALOG_SENSOR,
                pin = "A0",
            ),
        )

        val cpp = FirmwareGenerator.generateFirmware(
            device = device,
            endpoints = endpoints,
            language = FirmwareLanguage.ARDUINO_CPP,
            firebaseConfig = primaryTestConfig,
            defaultWifiSsid = "HomeWiFi",
            defaultWifiPass = "Pass1234",
        )
        assertTrue(cpp.contains("#define D1 5"))
        assertTrue(cpp.contains("""{ "D1", D1 }"""))
        assertTrue(cpp.contains("""#define DEFAULT_WIFI_SSID "HomeWiFi""""))
        assertTrue(cpp.contains("""#define DEFAULT_WIFI_PASS "Pass1234""""))
        assertTrue(cpp.contains("void writeRelay(int gpio, bool turnOn)"))
        assertTrue(cpp.contains("/documents/devices/"))
        assertFalse(cpp.contains("/documents/nodes/"))
        assertTrue(cpp.contains("void sendHeartbeat()"))
        assertTrue(cpp.contains("analogRead(A0)"))
        assertTrue(cpp.contains("DynamicJsonDocument doc(2048);"))
        assertTrue(cpp.contains("""server.on("/toggle""""))
        assertTrue(cpp.contains(primaryTestConfig.apiKey))
        assertTrue(cpp.contains(primaryTestConfig.projectId))
        assertFalse(cpp.contains("Firebase_ESP_Client.h"))
        assertFalse(cpp.contains("ESPAsyncWebServer.h"))

        val py = FirmwareGenerator.generateFirmware(
            device = device,
            endpoints = endpoints,
            language = FirmwareLanguage.MICROPYTHON,
            firebaseConfig = alternateTestConfig,
            defaultWifiSsid = "HomeWiFi",
            defaultWifiPass = "Pass1234",
        )
        assertTrue(py.contains("Pin(5, Pin.OUT"))
        assertTrue(py.contains("ADC(0)"))
        assertTrue(py.contains("uasyncio"))
        assertTrue(py.contains("/documents/devices/"))
        assertFalse(py.contains("/documents/nodes/"))
        assertTrue(py.contains("async def send_heartbeat():"))
        assertTrue(py.contains(alternateTestConfig.apiKey))
        assertTrue(py.contains(alternateTestConfig.projectId))
        assertTrue(py.contains(alternateTestConfig.firestoreDatabaseId))
    }

    @Test
    fun normalizeEsp32RelayPin_preservesEsp8266PinsAndNormalizesEsp32Pins() {
        assertNull(FirmwareGenerator.normalizeEsp32RelayPin("D0"))
        assertNull(FirmwareGenerator.normalizeEsp32RelayPin("D2"))
        assertNull(FirmwareGenerator.normalizeEsp32RelayPin("D4"))
        assertNull(FirmwareGenerator.normalizeEsp32RelayPin("D5"))
        assertNull(FirmwareGenerator.normalizeEsp32RelayPin("A0"))

        assertEquals("R1", FirmwareGenerator.normalizeEsp32RelayPin("R1"))
        assertEquals("R1", FirmwareGenerator.normalizeEsp32RelayPin("R1 (GPIO 13)"))
        assertEquals("R1", FirmwareGenerator.normalizeEsp32RelayPin("GPIO13"))
        assertEquals("R14", FirmwareGenerator.normalizeEsp32RelayPin("GPIO4"))
        assertEquals("R16", FirmwareGenerator.normalizeEsp32RelayPin("15"))

        assertEquals("R1", FirmwareGenerator.normalizeCanonicalPin("R1 (GPIO 13)", isEsp32 = true))
        assertEquals("R14", FirmwareGenerator.normalizeCanonicalPin("GPIO 4", isEsp32 = true))
        assertEquals("D1", FirmwareGenerator.normalizeCanonicalPin("D1 (GPIO 5)", isEsp32 = false))
    }

    @Test
    fun allSetupSketches_configureStaticSoftApIpAndPort80Routes() {
        val esp32Full = FirmwareGenerator.generateFirmware(
            device = Device(deviceId = "esp32_ap", name = "ESP32 Hub", boardType = Device.BOARD_ESP32),
            endpoints = emptyList(),
            language = FirmwareLanguage.ARDUINO_CPP,
            firebaseConfig = primaryTestConfig,
        )
        val esp8266Full = FirmwareGenerator.generateFirmware(
            device = Device(deviceId = "esp8266_ap", name = "ESP8266 Hub", boardType = Device.BOARD_ESP8266),
            endpoints = emptyList(),
            language = FirmwareLanguage.ARDUINO_CPP,
            firebaseConfig = primaryTestConfig,
        )
        val esp32Boilerplate = FirmwareGenerator.esp32CaptivePortalBoilerplate()
        val esp8266Boilerplate = FirmwareGenerator.esp8266CaptivePortalBoilerplate()

        listOf(
            "ESP32 full" to esp32Full,
            "ESP8266 full" to esp8266Full,
            "ESP32 boilerplate" to esp32Boilerplate,
            "ESP8266 boilerplate" to esp8266Boilerplate,
        ).forEach { (label, code) ->
            assertTrue("$label missing apIP(192, 168, 4, 1)", code.contains("IPAddress apIP(192, 168, 4, 1);"))
            assertTrue("$label missing netMask", code.contains("IPAddress netMask(255, 255, 255, 0);"))
            assertTrue("$label missing softAPConfig", code.contains("WiFi.softAPConfig(apIP, apIP, netMask);"))
            assertTrue("$label missing softAP", code.contains("WiFi.softAP(SETUP_AP_SSID)"))
            assertTrue("$label missing GET / route", code.contains("""server.on("/", HTTP_GET"""))
            assertTrue("$label missing GET /status route", code.contains("""server.on("/status", HTTP_GET"""))
            assertTrue("$label missing POST /config route", code.contains("""server.on("/config", HTTP_POST"""))
            assertTrue("$label missing server.begin()", code.contains("server.begin();"))
            assertTrue("$label missing Connection: close", code.contains("""server.sendHeader("Connection", "close");"""))
            assertTrue("$label missing listening log", code.contains("HTTP Server listening on http://192.168.4.1:80"))
        }
    }

    @Test
    fun firebaseConfigProvider_returnsUnavailableWhenFirebaseNotInitialized() {
        val result = FirebaseConfigProvider.resolveConfig()
        assertTrue(result is FirebaseConfigResult.Unavailable)
        val reason = (result as FirebaseConfigResult.Unavailable).reason
        assertTrue(reason.contains("Tools -> Firebase"))
    }
}
