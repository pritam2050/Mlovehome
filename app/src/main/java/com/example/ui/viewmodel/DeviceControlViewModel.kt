package com.example.ui.viewmodel

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.firebase.DeviceActivityMonitor
import com.example.data.firebase.DeviceActivityState
import com.example.data.firebase.DevicesSnapshot
import com.example.data.firebase.SmartHomeRepository
import com.example.data.model.Device
import com.example.data.model.Endpoint
import com.example.data.remote.CloudFunctionsApi
import com.example.data.remote.CloudRelayCommandRequest
import com.example.data.remote.DeviceConnectionMode
import com.example.data.remote.LocalApiClient
import com.example.data.remote.LocalDeviceIpStore
import com.example.data.remote.NetworkModule
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout

data class DeviceControlUiState(
    val connectionModes: Map<String, DeviceConnectionMode> = emptyMap(),
    val resolvedLocalIps: Map<String, String> = emptyMap(),
    val localRelayOverrides: Map<String, Boolean> = emptyMap(),
    val localAnalogOverrides: Map<String, Long> = emptyMap(),
    val pendingEndpointIds: Set<String> = emptySet(),
    val isWifiConnected: Boolean = true,
)

/**
 * Coordinates real-time device presence evaluation, relay switching, and sensor reads
 * with automatic Cloud-to-Local Wi-Fi Fallback.
 *
 * Strategy:
 * 1. Combine Firestore device snapshots + cache metadata with a lifecycle-aware 5-second ticker
 *    (`DeviceActivityMonitor.tickerFlow()`) via `SharingStarted.WhileSubscribed(5000)` so nodes
 *    automatically flip to OFFLINE after 50 seconds without heartbeat—never writing offline state
 *    back to Firestore.
 * 2. Persist every known NodeMCU local IP into DataStore so LAN IPs are never hardcoded.
 * 3. When a node is online in Cloud Firestore, attempt Cloud Firestore update (bounded by timeout).
 * 4. If the node is offline in Firestore OR the Firebase request fails/times out, automatically
 *    fall back to a direct local OkHttp/Retrofit call to `http://<LOCAL_IP>/toggle`.
 */
class DeviceControlViewModel(
    private val repository: SmartHomeRepository,
    appContext: Context,
    private val cloudFunctionsApi: CloudFunctionsApi = NetworkModule.cloudFunctionsApi,
    private val localApiClient: LocalApiClient = LocalApiClient(appContext),
    private val localIpStore: LocalDeviceIpStore = LocalDeviceIpStore(appContext),
) : ViewModel() {

    private val _devicesSnapshot = MutableStateFlow(
        DevicesSnapshot(devices = emptyList(), isFromCache = true)
    )

    private val _uiState = MutableStateFlow(
        DeviceControlUiState(isWifiConnected = localApiClient.isConnectedToLocalWifi())
    )
    val uiState: StateFlow<DeviceControlUiState> = _uiState.asStateFlow()

    /**
     * Reactive per-device Cloud presence map re-evaluated every 5 seconds while UI is subscribed.
     */
    val deviceActivity: StateFlow<Map<String, DeviceActivityState>> = combine(
        _devicesSnapshot,
        DeviceActivityMonitor.tickerFlow(),
    ) { snapshot, nowMs ->
        DeviceActivityMonitor.evaluateAll(
            devices = snapshot.devices,
            isFromCache = snapshot.isFromCache,
            currentTimeMs = nowMs,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = emptyMap(),
    )

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 10)
    val events: SharedFlow<String> = _events.asSharedFlow()

    init {
        viewModelScope.launch {
            val cached = localIpStore.getAllCachedIps()
            if (cached.isNotEmpty()) {
                _uiState.update { it.copy(resolvedLocalIps = cached) }
            }
        }
    }

    /**
     * Synchronizes device metadata & presence from Firestore into DataStore IP cache and probes
     * offline devices over LAN to automatically detect "Local Mode".
     */
    fun syncAndProbeDevices(
        devices: List<Device>,
        isFromCache: Boolean = false,
        activityByDeviceId: Map<String, DeviceActivityState> = emptyMap(),
    ) {
        _devicesSnapshot.value = DevicesSnapshot(devices = devices, isFromCache = isFromCache)

        viewModelScope.launch {
            val wifiAvailable = localApiClient.isConnectedToLocalWifi()
            val internetAvailable = localApiClient.hasValidatedInternet()
            val updatedIps = _uiState.value.resolvedLocalIps.toMutableMap()
            val updatedModes = _uiState.value.connectionModes.toMutableMap()
            val nowMs = System.currentTimeMillis()

            for (device in devices) {
                val firestoreIp = LocalDeviceIpStore.sanitizeHost(device.localIp)
                if (firestoreIp != null) {
                    localIpStore.saveLocalIp(device.deviceId, firestoreIp)
                    updatedIps[device.deviceId] = firestoreIp
                } else if (!updatedIps.containsKey(device.deviceId)) {
                    localIpStore.getLocalIp(device.deviceId)?.let { cachedIp ->
                        updatedIps[device.deviceId] = cachedIp
                    }
                }

                val isCloudOnline = activityByDeviceId[device.deviceId]?.isOnline
                    ?: DeviceActivityMonitor.isNodeOnline(
                        lastSeen = device.lastSeen,
                        isFromCache = isFromCache,
                        currentTimeMs = nowMs,
                    )

                if (isCloudOnline && internetAvailable) {
                    updatedModes[device.deviceId] = DeviceConnectionMode.CLOUD
                } else {
                    val candidateIp = updatedIps[device.deviceId]
                    if (wifiAvailable && candidateIp != null) {
                        val probe = localApiClient.probeNodeStatus(candidateIp)
                        updatedModes[device.deviceId] = if (probe.isSuccess) {
                            DeviceConnectionMode.LOCAL
                        } else if (isCloudOnline) {
                            DeviceConnectionMode.CLOUD
                        } else {
                            DeviceConnectionMode.OFFLINE
                        }
                    } else {
                        updatedModes[device.deviceId] = if (isCloudOnline) {
                            DeviceConnectionMode.CLOUD
                        } else {
                            DeviceConnectionMode.OFFLINE
                        }
                    }
                }
            }

            _uiState.update {
                it.copy(
                    connectionModes = updatedModes,
                    resolvedLocalIps = updatedIps,
                    isWifiConnected = wifiAvailable,
                )
            }
        }
    }

    /**
     * Attempts Cloud toggle via Firebase first (when strictly online via heartbeat), catches
     * internet/timeout failures, and seamlessly falls back to a direct local HTTP call.
     */
    fun toggleRelayWithFallback(
        device: Device,
        endpoint: Endpoint,
        isCloudOnline: Boolean? = null,
        preferLocalWhenAvailable: Boolean = false,
    ) {
        val currentEffectiveState = _uiState.value.localRelayOverrides[endpoint.endpointId]
            ?: endpoint.relayState
        val targetState = !currentEffectiveState

        viewModelScope.launch {
            _uiState.update {
                it.copy(pendingEndpointIds = it.pendingEndpointIds + endpoint.endpointId)
            }

            val resolvedIp = resolveTargetLocalIp(device)
            val wifiConnected = localApiClient.isConnectedToLocalWifi()
            val internetAvailable = localApiClient.hasValidatedInternet()
            val snapshot = _devicesSnapshot.value
            val effectiveOnline = isCloudOnline
                ?: deviceActivity.value[device.deviceId]?.isOnline
                ?: DeviceActivityMonitor.isNodeOnline(device.lastSeen, snapshot.isFromCache)

            _uiState.update { it.copy(isWifiConnected = wifiConnected) }

            // If NodeMCU is offline in Cloud or internet is unavailable on local Wi-Fi,
            // route directly to the node's LAN WebServer.
            if (!effectiveOnline || (!internetAvailable && wifiConnected && !resolvedIp.isNullOrBlank())) {
                executeLocalFallbackToggle(
                    device = device,
                    endpoint = endpoint,
                    targetState = targetState,
                    localIp = resolvedIp,
                    wifiConnected = wifiConnected,
                    reason = if (!effectiveOnline) "NodeMCU offline in Cloud" else "No internet on local Wi-Fi",
                )
                clearPending(endpoint.endpointId)
                return@launch
            }

            val canonicalPin = com.example.firmware.FirmwareGenerator.normalizeCanonicalPin(
                pinCode = endpoint.pin,
                isEsp32 = device.isEsp32,
            )

            // Try Firebase Cloud toggle first with timeout guard (atomic WriteBatch to endpoints + devices.relays)
            var cloudSucceeded = false
            var cloudFailureReason: String? = null
            try {
                withTimeout(FIREBASE_OPERATION_TIMEOUT_MS) {
                    repository.toggleRelay(
                        endpointId = endpoint.endpointId,
                        newState = targetState,
                        deviceId = device.deviceId,
                        pin = canonicalPin,
                        isEsp32 = device.isEsp32,
                    ).getOrThrow()
                }
                cloudSucceeded = true
                _uiState.update { state ->
                    state.copy(
                        connectionModes = state.connectionModes + (device.deviceId to DeviceConnectionMode.CLOUD),
                        localRelayOverrides = state.localRelayOverrides - endpoint.endpointId,
                    )
                }

                // Optionally mirror command on LAN if user enabled LAN + Cloud low-latency mode
                if (preferLocalWhenAvailable && wifiConnected && resolvedIp != null) {
                    localApiClient.toggleRelay(
                        localIp = resolvedIp,
                        pin = canonicalPin,
                        targetState = targetState,
                        isEsp32 = device.isEsp32,
                    )
                } else {
                    dispatchCloudFunctionQuietly(device.deviceId, endpoint.endpointId, canonicalPin, targetState)
                }
            } catch (e: TimeoutCancellationException) {
                cloudFailureReason = "Firebase request timed out"
                Log.w(TAG, "Firebase relay toggle timed out for ${device.deviceId}", e)
            } catch (e: CancellationException) {
                clearPending(endpoint.endpointId)
                throw e
            } catch (e: Exception) {
                cloudFailureReason = e.localizedMessage ?: "Firebase unreachable"
                Log.w(TAG, "Firebase relay toggle failed for ${device.deviceId}: $cloudFailureReason")
            }

            if (!cloudSucceeded) {
                executeLocalFallbackToggle(
                    device = device,
                    endpoint = endpoint,
                    targetState = targetState,
                    localIp = resolvedIp,
                    wifiConnected = wifiConnected,
                    reason = cloudFailureReason ?: "Cloud unreachable",
                )
            }

            clearPending(endpoint.endpointId)
        }
    }

    private suspend fun executeLocalFallbackToggle(
        device: Device,
        endpoint: Endpoint,
        targetState: Boolean,
        localIp: String?,
        wifiConnected: Boolean,
        reason: String,
    ) {
        if (!wifiConnected) {
            _uiState.update { state ->
                state.copy(
                    connectionModes = state.connectionModes + (device.deviceId to DeviceConnectionMode.OFFLINE)
                )
            }
            _events.tryEmit("$reason, and Android device is not connected to local Wi-Fi.")
            return
        }

        if (localIp.isNullOrBlank()) {
            _uiState.update { state ->
                state.copy(
                    connectionModes = state.connectionModes + (device.deviceId to DeviceConnectionMode.OFFLINE)
                )
            }
            _events.tryEmit("$reason, and no local IP is cached for ${device.name}. Edit device to set LAN IP.")
            return
        }

        localApiClient.toggleRelay(
            localIp = localIp,
            pin = endpoint.pin,
            targetState = targetState,
            isEsp32 = device.isEsp32,
        )
            .onSuccess { resp ->
                _uiState.update { state ->
                    state.copy(
                        connectionModes = state.connectionModes + (device.deviceId to DeviceConnectionMode.LOCAL),
                        resolvedLocalIps = state.resolvedLocalIps + (device.deviceId to localIp),
                        localRelayOverrides = state.localRelayOverrides + (endpoint.endpointId to resp.state),
                    )
                }
                _events.tryEmit(
                    "Local Mode ($localIp): ${endpoint.name} (${endpoint.pin}) -> ${if (resp.state) "ON" else "OFF"}"
                )
            }
            .onFailure { lanErr ->
                _uiState.update { state ->
                    state.copy(
                        connectionModes = state.connectionModes + (device.deviceId to DeviceConnectionMode.OFFLINE)
                    )
                }
                _events.tryEmit("Local fallback failed on $localIp: ${lanErr.localizedMessage}")
            }
    }

    /**
     * Reads analogRead(A0) telemetry via Cloud or automatic Local Wi-Fi Fallback.
     */
    fun readAnalogA0WithFallback(
        device: Device,
        endpoint: Endpoint,
        isCloudOnline: Boolean? = null,
    ) {
        viewModelScope.launch {
            val resolvedIp = resolveTargetLocalIp(device)
            val wifiConnected = localApiClient.isConnectedToLocalWifi()
            val effectiveOnline = isCloudOnline
                ?: deviceActivity.value[device.deviceId]?.isOnline
                ?: DeviceActivityMonitor.isNodeOnline(device.lastSeen, _devicesSnapshot.value.isFromCache)

            if (effectiveOnline) {
                try {
                    val token = withTimeout(FIREBASE_OPERATION_TIMEOUT_MS) {
                        Firebase.auth.currentUser?.getIdToken(false)?.await()?.token
                    }
                    if (!token.isNullOrBlank()) {
                        val resp = withTimeout(FIREBASE_OPERATION_TIMEOUT_MS) {
                            cloudFunctionsApi.getDeviceTelemetry("Bearer $token", device.deviceId)
                        }
                        val analog = resp.analogA0?.toLong()?.coerceIn(0L, 4095L)
                        if (analog != null) {
                            repository.updateAnalogSensor(endpoint.endpointId, analog, endpoint.unit)
                            _uiState.update { state ->
                                state.copy(
                                    connectionModes = state.connectionModes + (device.deviceId to DeviceConnectionMode.CLOUD),
                                    localAnalogOverrides = state.localAnalogOverrides - endpoint.endpointId,
                                )
                            }
                            _events.tryEmit("Cloud A0 telemetry synced: $analog")
                            return@launch
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Cloud telemetry failed, trying local Wi-Fi fallback: ${e.message}")
                }
            }

            if (wifiConnected && resolvedIp != null) {
                localApiClient.readAnalogA0(resolvedIp)
                    .onSuccess { reading ->
                        val raw = reading.rawValue.toLong().coerceIn(0L, 4095L)
                        _uiState.update { state ->
                            state.copy(
                                connectionModes = state.connectionModes + (device.deviceId to DeviceConnectionMode.LOCAL),
                                localAnalogOverrides = state.localAnalogOverrides + (endpoint.endpointId to raw),
                            )
                        }
                        if (effectiveOnline) {
                            repository.updateAnalogSensor(endpoint.endpointId, raw, reading.unit)
                        }
                        _events.tryEmit("Local Mode A0 ($resolvedIp): $raw (${String.format(java.util.Locale.US, "%.2fV", reading.voltage)})")
                    }
                    .onFailure {
                        _events.tryEmit("NodeMCU unreachable over Cloud & LAN ($resolvedIp). Showing last reading (${endpoint.analogValue}).")
                    }
            } else {
                _events.tryEmit("No local Wi-Fi IP available for ${device.name}. Showing cached A0 (${endpoint.analogValue}).")
            }
        }
    }

    private suspend fun resolveTargetLocalIp(device: Device): String? {
        val fromFirestore = LocalDeviceIpStore.sanitizeHost(device.localIp)
        if (fromFirestore != null) {
            localIpStore.saveLocalIp(device.deviceId, fromFirestore)
            return fromFirestore
        }
        return _uiState.value.resolvedLocalIps[device.deviceId]
            ?: localIpStore.getLocalIp(device.deviceId)
    }

    private fun clearPending(endpointId: String) {
        _uiState.update { it.copy(pendingEndpointIds = it.pendingEndpointIds - endpointId) }
    }

    private suspend fun dispatchCloudFunctionQuietly(
        deviceId: String,
        endpointId: String,
        pin: String,
        state: Boolean,
    ) {
        try {
            val token = Firebase.auth.currentUser?.getIdToken(false)?.await()?.token ?: return
            cloudFunctionsApi.triggerCloudRelay(
                bearerToken = "Bearer $token",
                deviceId = deviceId,
                request = CloudRelayCommandRequest(
                    endpointId = endpointId,
                    pin = pin,
                    relayState = state,
                ),
            )
        } catch (e: Exception) {
            Log.d(TAG, "Optional device-api Cloud Function skipped: ${e.message}")
        }
    }

    private companion object {
        const val TAG = "DeviceControlVM"
        const val FIREBASE_OPERATION_TIMEOUT_MS = 3500L
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
