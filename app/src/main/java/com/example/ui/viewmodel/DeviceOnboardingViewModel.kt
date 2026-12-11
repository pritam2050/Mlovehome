package com.example.ui.viewmodel

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ble.BleProvisioningManager
import com.example.ble.BleProvisioningState
import com.example.ble.ScannedBleNode
import com.example.data.firebase.ActiveFirebaseConfig
import com.example.data.firebase.FirebaseConfigProvider
import com.example.data.firebase.FirebaseConfigResult
import com.example.data.firebase.SmartHomeRepository
import com.example.data.model.Device
import com.example.data.remote.LocalApiClient
import com.example.data.remote.LocalDeviceIpStore
import com.example.firmware.BoardType
import com.example.firmware.FirmwareGenerator
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

data class WifiApNode(
    val ssid: String,
    val bssid: String,
    val rssi: Int,
    val isEspHotspot: Boolean,
)

sealed interface WifiOnboardingState {
    data object Idle : WifiOnboardingState
    data object Scanning : WifiOnboardingState
    data class ConnectingHotspot(val ssid: String) : WifiOnboardingState
    data class ConnectedHotspot(val ssid: String) : WifiOnboardingState
    data class Provisioned(val nodeName: String, val macAddress: String, val localIp: String?) : WifiOnboardingState
    data class Error(val message: String) : WifiOnboardingState
}

data class DeviceOnboardingUiState(
    val selectedBoard: BoardType = BoardType.ESP32,
    val hasPermissions: Boolean = false,
    val wifiState: WifiOnboardingState = WifiOnboardingState.Idle,
    val wifiAccessPoints: List<WifiApNode> = emptyList(),
    val selectedWifiAp: WifiApNode? = null,
    val isSavingDevice: Boolean = false,
    val esp8266SetupConfirmed: Boolean = false,
    val activeFirebaseConfig: ActiveFirebaseConfig? = null,
    val firebaseConfigError: String? = null,
    val errorMessage: String? = null,
)

sealed interface OnboardingNavigationEvent {
    data class OpenPinConfiguration(val deviceId: String) : OnboardingNavigationEvent
}

class DeviceOnboardingViewModel(
    private val repository: SmartHomeRepository,
    appContext: Context,
) : ViewModel() {

    private val context = appContext.applicationContext
    val bleManager = BleProvisioningManager(context)
    private val localIpStore = LocalDeviceIpStore(context)
    private val localApiClient = LocalApiClient(context)
    private val wifiManager = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val initialConfigResult = FirebaseConfigProvider.resolveConfig(context)
    private val _uiState = MutableStateFlow(
        DeviceOnboardingUiState(
            hasPermissions = checkAllPermissions(),
            activeFirebaseConfig = (initialConfigResult as? FirebaseConfigResult.Available)?.config,
            firebaseConfigError = (initialConfigResult as? FirebaseConfigResult.Unavailable)?.reason,
        )
    )
    val uiState: StateFlow<DeviceOnboardingUiState> = _uiState.asStateFlow()

    val bleNodes: StateFlow<List<ScannedBleNode>> = bleManager.scannedNodes
    val bleState: StateFlow<BleProvisioningState> = bleManager.state

    private val _navigationEvents = MutableSharedFlow<OnboardingNavigationEvent>(extraBufferCapacity = 4)
    val navigationEvents: SharedFlow<OnboardingNavigationEvent> = _navigationEvents.asSharedFlow()

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var wifiScanReceiver: BroadcastReceiver? = null

    fun requiredPermissions(): List<String> {
        val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms += Manifest.permission.BLUETOOTH_SCAN
            perms += Manifest.permission.BLUETOOTH_CONNECT
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms += Manifest.permission.NEARBY_WIFI_DEVICES
        }
        return perms
    }

    fun refreshPermissions() {
        _uiState.update { it.copy(hasPermissions = checkAllPermissions()) }
    }

    private fun checkAllPermissions(): Boolean {
        val basePerms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            basePerms += Manifest.permission.BLUETOOTH_SCAN
            basePerms += Manifest.permission.BLUETOOTH_CONNECT
        }
        return basePerms.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun selectBoard(board: BoardType) {
        bleManager.stopScan()
        _uiState.update {
            it.copy(
                selectedBoard = board,
                errorMessage = null,
                wifiState = WifiOnboardingState.Idle,
            )
        }
    }

    fun confirmEsp8266Flashed() {
        _uiState.update { it.copy(esp8266SetupConfirmed = true) }
    }

    // --- ESP32 BLE ONBOARDING ---

    fun startEsp32BleScan(filterMyLoveHomeOnly: Boolean = false) {
        refreshPermissions()
        bleManager.startScan(filterMyLoveHomeOnly)
    }

    fun stopEsp32BleScan() {
        bleManager.stopScan()
    }

    fun pairAndProvisionEsp32(
        node: ScannedBleNode,
        wifiSsid: String,
        wifiPassword: String,
        ownerUid: String,
    ) {
        val activeConfig = when (val res = FirebaseConfigProvider.resolveConfig(context)) {
            is FirebaseConfigResult.Available -> {
                _uiState.update { it.copy(activeFirebaseConfig = res.config, firebaseConfigError = null) }
                res.config
            }
            is FirebaseConfigResult.Unavailable -> {
                _uiState.update { it.copy(activeFirebaseConfig = null, firebaseConfigError = res.reason) }
                null
            }
        }
        val derivedNodeId = "esp32_${node.macAddress.replace(":", "").lowercase()}"
        bleManager.connectAndProvision(
            node = node,
            wifiSsid = wifiSsid,
            wifiPassword = wifiPassword,
            ownerUid = ownerUid,
            firebaseApiKey = activeConfig?.apiKey.orEmpty(),
            firestoreServerUrl = activeConfig?.defaultFirestoreNodeUrl(derivedNodeId).orEmpty(),
        )
    }

    // --- ESP8266 WIFI AP ONBOARDING ---

    @SuppressLint("MissingPermission")
    fun startEsp8266WifiScan() {
        refreshPermissions()
        if (!checkAllPermissions()) {
            _uiState.update {
                it.copy(wifiState = WifiOnboardingState.Error("Location and Nearby permissions are required for Wi-Fi AP scanning."))
            }
            return
        }
        val wm = wifiManager
        if (wm == null) {
            _uiState.update {
                it.copy(wifiState = WifiOnboardingState.Error("Wi-Fi service unavailable on this device."))
            }
            return
        }
        if (!wm.isWifiEnabled) {
            _uiState.update {
                it.copy(wifiState = WifiOnboardingState.Error("Wi-Fi is disabled. Enable Wi-Fi to scan for NodeMCU SoftAP."))
            }
            return
        }

        _uiState.update { it.copy(wifiState = WifiOnboardingState.Scanning, errorMessage = null) }
        registerWifiScanReceiver()

        @Suppress("DEPRECATION")
        val started = try {
            wm.startScan()
        } catch (e: SecurityException) {
            _uiState.update {
                it.copy(wifiState = WifiOnboardingState.Error("Wi-Fi scan permission denied: ${e.message}"))
            }
            return
        }

        // Immediately emit cached scan results so UI stays responsive even if throttled
        publishWifiScanResults(wm)
        if (!started) {
            Log.w(TAG, "WifiManager.startScan() throttled; using latest cached scan results")
        }
    }

    @SuppressLint("MissingPermission")
    private fun publishWifiScanResults(wm: WifiManager) {
        val results = try {
            wm.scanResults.orEmpty()
        } catch (_: SecurityException) {
            emptyList()
        }

        val mapped = results
            .filter { it.SSID.isNotBlank() }
            .distinctBy { it.SSID }
            .map { res ->
                val isEsp = res.SSID.equals(FirmwareGenerator.SETUP_AP_SSID, ignoreCase = true) ||
                    res.SSID.contains("HappyHome", ignoreCase = true) ||
                    res.SSID.contains("MyLoveHome", ignoreCase = true) ||
                    res.SSID.contains("ESP", ignoreCase = true) ||
                    res.SSID.contains("NodeMCU", ignoreCase = true) ||
                    res.SSID.contains("AI-THINKER", ignoreCase = true)
                WifiApNode(
                    ssid = res.SSID,
                    bssid = res.BSSID.orEmpty().uppercase(),
                    rssi = res.level,
                    isEspHotspot = isEsp,
                )
            }
            .sortedWith(
                compareByDescending<WifiApNode> { it.ssid.equals(FirmwareGenerator.SETUP_AP_SSID, ignoreCase = true) }
                    .thenByDescending { it.isEspHotspot }
                    .thenByDescending { it.rssi }
            )

        _uiState.update {
            it.copy(
                wifiAccessPoints = mapped,
                wifiState = if (it.wifiState is WifiOnboardingState.Scanning) WifiOnboardingState.Idle else it.wifiState,
            )
        }
    }

    private fun registerWifiScanReceiver() {
        if (wifiScanReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                wifiManager?.let { publishWifiScanResults(it) }
            }
        }
        wifiScanReceiver = receiver
        val filter = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter)
        }
    }

    fun selectWifiAp(ap: WifiApNode) {
        _uiState.update { it.copy(selectedWifiAp = ap, errorMessage = null) }
    }

    fun connectToEsp8266HotspotAndProvision(
        hotspotSsid: String,
        hotspotPass: String,
        homeWifiSsid: String,
        homeWifiPass: String,
        deviceName: String,
        apiKey: String = "",
        serverUrl: String = "",
    ) {
        if (hotspotSsid.isBlank() || homeWifiSsid.isBlank()) {
            _uiState.update {
                it.copy(wifiState = WifiOnboardingState.Error("Hotspot SSID and Home Wi-Fi SSID are required."))
            }
            return
        }

        _uiState.update { it.copy(wifiState = WifiOnboardingState.ConnectingHotspot(hotspotSsid)) }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && connectivityManager != null) {
            val specifierBuilder = WifiNetworkSpecifier.Builder().setSsid(hotspotSsid)
            if (hotspotPass.isNotBlank()) {
                specifierBuilder.setWpa2Passphrase(hotspotPass)
            }
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(specifierBuilder.build())
                .build()

            unregisterNetworkCallback()
            val provisioningStarted = AtomicBoolean(false)
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (!provisioningStarted.compareAndSet(false, true)) return
                    connectivityManager.bindProcessToNetwork(network)
                    _uiState.update { it.copy(wifiState = WifiOnboardingState.ConnectedHotspot(hotspotSsid)) }
                    pushWifiCredentialsToSetupAp(
                        homeSsid = homeWifiSsid,
                        homePass = homeWifiPass,
                        apiKey = apiKey,
                        serverUrl = serverUrl,
                        deviceName = deviceName,
                        fallbackMac = _uiState.value.selectedWifiAp?.bssid ?: "AA:BB:CC:DD:EE:01",
                        boundNetwork = network,
                    )
                }

                override fun onUnavailable() {
                    connectivityManager.bindProcessToNetwork(null)
                    unregisterNetworkCallback()
                    _uiState.update {
                        it.copy(
                            wifiState = WifiOnboardingState.Error(
                                "Could not connect to $hotspotSsid. Verify the node is powered on in ${FirmwareGenerator.SETUP_AP_SSID} AP mode."
                            )
                        )
                    }
                }
            }
            networkCallback = callback
            connectivityManager.requestNetwork(request, callback)
        } else {
            // Pre-API 29 or direct AP fallback: POST directly to http://192.168.4.1/config
            pushWifiCredentialsToSetupAp(
                homeSsid = homeWifiSsid,
                homePass = homeWifiPass,
                apiKey = apiKey,
                serverUrl = serverUrl,
                deviceName = deviceName,
                fallbackMac = _uiState.value.selectedWifiAp?.bssid ?: "AA:BB:CC:DD:EE:01",
                boundNetwork = null,
            )
        }
    }

    fun provisionAlreadyConnectedAp(
        hotspotSsid: String,
        homeWifiSsid: String,
        homeWifiPass: String,
        deviceName: String,
        apiKey: String = "",
        serverUrl: String = "",
    ) {
        if (homeWifiSsid.isBlank()) {
            _uiState.update {
                it.copy(wifiState = WifiOnboardingState.Error("Home Wi-Fi SSID is required."))
            }
            return
        }
        val activeApNetwork = localApiClient.resolveActiveWifiApNetwork()
        if (activeApNetwork != null) {
            connectivityManager?.bindProcessToNetwork(activeApNetwork)
        }
        _uiState.update {
            it.copy(
                wifiState = WifiOnboardingState.ConnectedHotspot(
                    ssid = hotspotSsid.ifBlank { FirmwareGenerator.SETUP_AP_SSID },
                )
            )
        }
        pushWifiCredentialsToSetupAp(
            homeSsid = homeWifiSsid,
            homePass = homeWifiPass,
            apiKey = apiKey,
            serverUrl = serverUrl,
            deviceName = deviceName,
            fallbackMac = _uiState.value.selectedWifiAp?.bssid ?: "AA:BB:CC:DD:EE:01",
            boundNetwork = activeApNetwork,
            skipInitialDhcpDelay = true,
        )
    }

    private fun pushWifiCredentialsToSetupAp(
        homeSsid: String,
        homePass: String,
        apiKey: String,
        serverUrl: String,
        deviceName: String,
        fallbackMac: String,
        boundNetwork: Network?,
        skipInitialDhcpDelay: Boolean = false,
    ) {
        viewModelScope.launch {
            try {
                val effectiveNetwork = boundNetwork ?: localApiClient.resolveActiveWifiApNetwork()
                if (effectiveNetwork != null) {
                    connectivityManager?.bindProcessToNetwork(effectiveNetwork)
                }

                // Allow DHCP lease & ESP32/ESP8266 WebServer TCP listener to settle after AP association
                if (!skipInitialDhcpDelay && effectiveNetwork != null) {
                    delay(AP_DHCP_SETTLE_DELAY_MS)
                }

                val activeConfig = when (val res = FirebaseConfigProvider.resolveConfig(context)) {
                    is FirebaseConfigResult.Available -> {
                        _uiState.update { it.copy(activeFirebaseConfig = res.config, firebaseConfigError = null) }
                        res.config
                    }
                    is FirebaseConfigResult.Unavailable -> {
                        _uiState.update { it.copy(activeFirebaseConfig = null, firebaseConfigError = res.reason) }
                        null
                    }
                }

                val resolvedApiKey = apiKey.trim().ifBlank { activeConfig?.apiKey.orEmpty() }
                if (resolvedApiKey.isBlank()) {
                    _uiState.update {
                        it.copy(
                            wifiState = WifiOnboardingState.Error(
                                "Firebase API key unavailable. Connect Firebase in Android Studio (Tools -> Firebase) first."
                            )
                        )
                    }
                    return@launch
                }

                val gatewayIp = localApiClient.resolveGatewayIp(effectiveNetwork)
                Log.d(TAG, "Provisioning SoftAP gateway=$gatewayIp (boundNetwork=${effectiveNetwork != null})")

                // Wait for port 80 HTTP server to come up (retries transient ECONNREFUSED after boot/AP join)
                val readyCheck = localApiClient.waitForSetupServerPort80(
                    apGatewayIp = gatewayIp,
                    boundNetwork = effectiveNetwork,
                )
                if (readyCheck.isFailure) {
                    val err = readyCheck.exceptionOrNull()!!
                    val diagnostic = buildProvisioningErrorMessage(gatewayIp, err)
                    Log.w(TAG, diagnostic, err)
                    _uiState.update { it.copy(wifiState = WifiOnboardingState.Error(diagnostic)) }
                    return@launch
                }

                // Brief settle so single-threaded ESP WebServer finishes closing the readiness socket
                delay(SOCKET_SETTLE_DELAY_MS)

                val statusProbe = localApiClient.probeNodeStatus(
                    localIp = gatewayIp,
                    boundNetwork = effectiveNetwork,
                ).getOrNull()
                val discoveredMac = statusProbe
                    ?.macAddress
                    ?.takeIf { it.isNotBlank() }
                    ?: fallbackMac
                val discoveredNodeId = statusProbe
                    ?.nodeId
                    ?.takeIf { it.isNotBlank() }
                    ?: "node_${discoveredMac.replace(":", "").lowercase()}"

                val resolvedServerUrl = serverUrl.trim().ifBlank {
                    activeConfig?.defaultFirestoreNodeUrl(discoveredNodeId).orEmpty()
                }

                // Brief pause before POST /config so single-socket ESP WebServer is ready
                delay(SOCKET_SETTLE_DELAY_MS)

                val provisionResult = localApiClient.provisionSetupAp(
                    ssid = homeSsid,
                    password = homePass,
                    apiKey = resolvedApiKey,
                    serverUrl = resolvedServerUrl,
                    nodeId = discoveredNodeId,
                    apGatewayIp = gatewayIp,
                    boundNetwork = effectiveNetwork,
                )

                provisionResult
                    .onSuccess {
                        _uiState.update {
                            it.copy(
                                wifiState = WifiOnboardingState.Provisioned(
                                    nodeName = deviceName.ifBlank { "MyLoveHome Node" },
                                    macAddress = discoveredMac,
                                    localIp = null,
                                )
                            )
                        }
                    }
                    .onFailure { err ->
                        val diagnostic = buildProvisioningErrorMessage(gatewayIp, err)
                        Log.w(TAG, diagnostic, err)
                        _uiState.update {
                            it.copy(wifiState = WifiOnboardingState.Error(diagnostic))
                        }
                    }
            } finally {
                // Always unbind so normal Mobile Data / Home Wi-Fi & Firestore resume immediately
                connectivityManager?.bindProcessToNetwork(null)
                unregisterNetworkCallback()
            }
        }
    }

    private fun buildProvisioningErrorMessage(gatewayIp: String, err: Throwable): String {
        val root = generateSequence(err) { it.cause }.lastOrNull() ?: err
        val rawDetail = buildString {
            append("POST http://$gatewayIp/config failed — ")
            append(err.localizedMessage ?: root.localizedMessage ?: "Unknown error")
            if (root !== err && err.localizedMessage?.contains(root.javaClass.simpleName) != true) {
                append(" [Cause: ${root.javaClass.simpleName}: ${root.localizedMessage}]")
            }
        }
        val isConnRefused = rawDetail.contains("ECONNREFUSED", ignoreCase = true) ||
            rawDetail.contains("Connection refused", ignoreCase = true)
        return if (isConnRefused) {
            "$rawDetail\n\n" +
                "Nothing is listening on port 80 at $gatewayIp. Verify:\n" +
                "1. You flashed the latest MyLoveHome sketch (factory-blank ESP32/ESP8266 boards refuse port 80).\n" +
                "2. You selected the \"${FirmwareGenerator.SETUP_AP_SSID}\" hotspot (not your home router).\n" +
                "3. Serial Monitor (115200 baud) prints: [SETUP] HTTP Server listening on http://192.168.4.1:80."
        } else {
            rawDetail
        }
    }

    fun registerDeviceInFirestore(
        name: String,
        macAddress: String,
        localIp: String?,
        roomId: String,
        boardType: BoardType,
        homeId: String = "",
    ) {
        if (name.isBlank() || macAddress.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Device name and MAC address are required.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isSavingDevice = true, errorMessage = null) }
            repository.createDevice(
                roomId = roomId.ifBlank { Device.UNASSIGNED },
                name = name.trim(),
                macAddress = macAddress.trim().uppercase(),
                localIp = localIp?.trim()?.ifBlank { null },
                boardType = boardType.id,
                status = Device.STATUS_ONLINE,
                homeId = homeId,
            ).onSuccess { deviceId ->
                localIpStore.saveLocalIp(deviceId, localIp)
                _uiState.update { it.copy(isSavingDevice = false) }
                _navigationEvents.tryEmit(OnboardingNavigationEvent.OpenPinConfiguration(deviceId))
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isSavingDevice = false,
                        errorMessage = err.localizedMessage ?: "Failed saving device to Firestore.",
                    )
                }
            }
        }
    }

    private fun unregisterNetworkCallback() {
        networkCallback?.let { cb ->
            try {
                connectivityManager?.unregisterNetworkCallback(cb)
            } catch (_: Exception) {
            }
            networkCallback = null
        }
    }

    override fun onCleared() {
        super.onCleared()
        bleManager.resetState()
        unregisterNetworkCallback()
        wifiScanReceiver?.let { receiver ->
            try {
                context.unregisterReceiver(receiver)
            } catch (_: Exception) {
            }
            wifiScanReceiver = null
        }
    }

    private companion object {
        const val TAG = "DeviceOnboardingVM"
        const val AP_DHCP_SETTLE_DELAY_MS = 1500L
        const val SOCKET_SETTLE_DELAY_MS = 350L
    }
}
