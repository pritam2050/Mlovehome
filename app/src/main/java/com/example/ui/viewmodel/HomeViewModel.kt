package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.firebase.DeviceActivityMonitor
import com.example.data.firebase.DeviceActivityState
import com.example.data.firebase.DevicesSnapshot
import com.example.data.firebase.SmartHomeRepository
import com.example.data.model.AdminNotification
import com.example.data.model.Device
import com.example.data.model.Endpoint
import com.example.data.model.Room
import com.example.data.model.UserProfile
import com.example.data.remote.AlexaSmartHomeRequest
import com.example.data.remote.CloudFunctionsApi
import com.example.data.remote.CloudRelayCommandRequest
import com.example.data.remote.GoogleSmartHomeRequest
import com.example.data.remote.NetworkModule
import com.example.data.remote.RelayCommandRequest
import com.example.ui.screens.AppliancePinMapping
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.UUID

sealed interface HomeUiState {
    data object Loading : HomeUiState
    data class Success(
        val rooms: List<Room>,
        val devices: List<Device>,
        val endpoints: List<Endpoint>,
        val selectedRoomId: String?,
        val userProfile: UserProfile?,
        val activeHomeId: String,
        val useLocalIpPreferred: Boolean,
        val googleHomeLinked: Boolean,
        val alexaLinked: Boolean,
        val deviceActivity: Map<String, DeviceActivityState> = emptyMap(),
        val isDevicesFromCache: Boolean = false,
    ) : HomeUiState {
        val onlineDevicesCount: Int
            get() = devices.count { deviceActivity[it.deviceId]?.isOnline == true }
        val activeRelaysCount: Int get() = endpoints.count { it.isRelay && it.relayState }
        val filteredDevices: List<Device>
            get() = if (selectedRoomId == null) devices else devices.filter { it.roomId == selectedRoomId }
    }

    data class Error(val message: String) : HomeUiState
}

data class EndpointDraft(
    val name: String,
    val type: String,
    val pin: String,
    val unit: String = "",
)

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(
    private val repository: SmartHomeRepository,
    private val currentUserId: String,
    private val cloudFunctionsApi: CloudFunctionsApi = NetworkModule.cloudFunctionsApi,
) : ViewModel() {

    private val selectedRoomId = MutableStateFlow<String?>(null)
    private val useLocalIpPreferred = MutableStateFlow(true)
    private val googleHomeLinked = MutableStateFlow(false)
    private val alexaLinked = MutableStateFlow(false)
    private val currentActiveHomeId = MutableStateFlow(currentUserId)
    private var ownerBackfillTriggered = false

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    val activeHomeIdFlow: StateFlow<String> = currentActiveHomeId.asStateFlow()

    private val profileFlow = repository.observeUserProfile(currentUserId)
        .onEach { profile ->
            val resolvedHomeId = profile?.effectiveHomeId(currentUserId) ?: currentUserId
            if (resolvedHomeId.isNotBlank()) {
                currentActiveHomeId.value = resolvedHomeId
            }
            if (!ownerBackfillTriggered && (profile == null || profile.canManageFamily)) {
                ownerBackfillTriggered = true
                viewModelScope.launch {
                    repository.backfillOwnerHomeIdIfNeeded(currentUserId)
                }
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = null,
        )

    private val resolvedHomeIdFlow = profileFlow
        .map { profile -> profile?.effectiveHomeId(currentUserId) ?: currentUserId }
        .distinctUntilChanged()

    private val homeRoomsFlow = resolvedHomeIdFlow.flatMapLatest { homeId ->
        if (homeId.isBlank()) flowOf(emptyList()) else repository.observeHomeRooms(homeId)
    }

    private val homeDevicesFlow = resolvedHomeIdFlow.flatMapLatest { homeId ->
        if (homeId.isBlank()) flowOf(DevicesSnapshot(emptyList(), false))
        else repository.observeHomeDevicesWithMetadata(homeId)
    }

    private val homeEndpointsFlow = resolvedHomeIdFlow.flatMapLatest { homeId ->
        if (homeId.isBlank()) flowOf(emptyList()) else repository.observeHomeEndpoints(homeId)
    }

    val uiState: StateFlow<HomeUiState> = combine(
        homeRoomsFlow,
        homeDevicesFlow,
        homeEndpointsFlow,
        profileFlow,
        DeviceActivityMonitor.tickerFlow(),
        selectedRoomId,
        useLocalIpPreferred,
        googleHomeLinked,
        alexaLinked,
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val rooms = values[0] as List<Room>
        val devicesSnapshot = values[1] as DevicesSnapshot
        @Suppress("UNCHECKED_CAST")
        val endpoints = values[2] as List<Endpoint>
        val profile = values[3] as UserProfile?
        val nowMs = values[4] as Long
        val roomFilter = values[5] as String?
        val localIpPref = values[6] as Boolean
        val googleLinked = values[7] as Boolean
        val alexaIsLinked = values[8] as Boolean

        val sortedDevices = devicesSnapshot.devices.sortedBy { it.name.lowercase() }
        val activityMap = DeviceActivityMonitor.evaluateAll(
            devices = sortedDevices,
            isFromCache = devicesSnapshot.isFromCache,
            currentTimeMs = nowMs,
        )
        val homeId = profile?.effectiveHomeId(currentUserId) ?: currentUserId

        HomeUiState.Success(
            rooms = rooms.sortedBy { it.name.lowercase() },
            devices = sortedDevices,
            endpoints = endpoints.sortedBy { it.pin },
            selectedRoomId = roomFilter,
            userProfile = profile,
            activeHomeId = homeId,
            useLocalIpPreferred = localIpPref,
            googleHomeLinked = googleLinked,
            alexaLinked = alexaIsLinked,
            deviceActivity = activityMap,
            isDevicesFromCache = devicesSnapshot.isFromCache,
        ) as HomeUiState
    }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing smart home state", rootError)
            emit(HomeUiState.Error(rootError.message ?: "Failed to sync smart home data"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = HomeUiState.Loading,
        )

    fun selectRoom(roomId: String?) {
        selectedRoomId.value = roomId
    }

    fun setLocalIpPreferred(enabled: Boolean) {
        useLocalIpPreferred.value = enabled
    }

    fun createRoom(name: String, icon: String) {
        if (name.isBlank()) return
        val homeId = currentActiveHomeId.value.ifBlank { currentUserId }
        viewModelScope.launch {
            _isBusy.value = true
            repository.createRoom(name, icon, homeId = homeId)
                .onSuccess { newId ->
                    selectedRoomId.value = newId
                    _events.tryEmit("Room \"$name\" created.")
                }
                .onFailure { _events.tryEmit(it.localizedMessage ?: "Failed to create room") }
            _isBusy.value = false
        }
    }

    fun deleteRoom(roomId: String) {
        viewModelScope.launch {
            repository.deleteRoom(roomId)
                .onSuccess {
                    if (selectedRoomId.value == roomId) selectedRoomId.value = null
                    _events.tryEmit("Room deleted.")
                }
                .onFailure { _events.tryEmit(it.localizedMessage ?: "Failed to delete room") }
        }
    }

    fun saveDevice(
        editingDevice: Device?,
        name: String,
        macAddress: String,
        localIp: String?,
        roomId: String,
        status: String,
        newEndpoints: List<EndpointDraft>,
    ) {
        if (name.isBlank() || macAddress.isBlank()) {
            _events.tryEmit("Node name and MAC address are required.")
            return
        }
        val homeId = currentActiveHomeId.value.ifBlank { currentUserId }
        viewModelScope.launch {
            _isBusy.value = true
            val resolvedRoomId = roomId.ifBlank { Device.UNASSIGNED }
            if (editingDevice == null) {
                repository.createDevice(
                    roomId = resolvedRoomId,
                    name = name,
                    macAddress = macAddress,
                    localIp = localIp,
                    status = status,
                    homeId = homeId,
                ).onSuccess { newDeviceId ->
                    newEndpoints.forEach { draft ->
                        repository.createEndpoint(
                            deviceId = newDeviceId,
                            name = draft.name,
                            type = draft.type,
                            pin = draft.pin,
                            relayState = false,
                            analogValue = if (draft.type == Endpoint.TYPE_ANALOG_SENSOR) 512L else 0L,
                            unit = draft.unit.ifBlank { null },
                            homeId = homeId,
                        )
                    }
                    _events.tryEmit("NodeMCU \"$name\" added with ${newEndpoints.size} endpoint(s).")
                }.onFailure {
                    _events.tryEmit(it.localizedMessage ?: "Failed to register NodeMCU")
                }
            } else {
                repository.updateDevice(
                    deviceId = editingDevice.deviceId,
                    roomId = resolvedRoomId,
                    name = name,
                    macAddress = macAddress,
                    localIp = localIp,
                    status = status,
                ).onSuccess {
                    newEndpoints.forEach { draft ->
                        repository.createEndpoint(
                            deviceId = editingDevice.deviceId,
                            name = draft.name,
                            type = draft.type,
                            pin = draft.pin,
                            relayState = false,
                            analogValue = if (draft.type == Endpoint.TYPE_ANALOG_SENSOR) 512L else 0L,
                            unit = draft.unit.ifBlank { null },
                            homeId = homeId,
                        )
                    }
                    _events.tryEmit("NodeMCU \"$name\" updated.")
                }.onFailure {
                    _events.tryEmit(it.localizedMessage ?: "Failed to update NodeMCU")
                }
            }
            _isBusy.value = false
        }
    }

    fun deleteDevice(device: Device, endpoints: List<Endpoint>) {
        viewModelScope.launch {
            _isBusy.value = true
            endpoints.filter { it.deviceId == device.deviceId }.forEach { ep ->
                repository.deleteEndpoint(ep.endpointId)
            }
            repository.deleteDevice(device.deviceId)
                .onSuccess { _events.tryEmit("Removed ${device.name}.") }
                .onFailure { _events.tryEmit(it.localizedMessage ?: "Failed to remove device") }
            _isBusy.value = false
        }
    }

    fun toggleRelay(device: Device, endpoint: Endpoint) {
        val targetState = !endpoint.relayState
        viewModelScope.launch {
            // 1. Real-time atomic Firestore state update (endpoints/{id} + devices/{deviceId}.relays.{pin})
            repository.toggleRelay(
                endpointId = endpoint.endpointId,
                newState = targetState,
                deviceId = device.deviceId,
                pin = endpoint.pin,
                isEsp32 = device.isEsp32,
            )
                .onFailure {
                    _events.tryEmit("Cloud sync failed: ${it.localizedMessage}")
                    return@launch
                }

            // 2. Direct Local IP HTTP call to NodeMCU if configured & enabled
            val ip = device.localIp.trim()
            if (useLocalIpPreferred.value && ip.isNotBlank()) {
                try {
                    NetworkModule.createLocalNodeApi(ip).setRelayState(
                        pin = endpoint.pin,
                        request = RelayCommandRequest(pin = endpoint.pin, state = targetState)
                    )
                    _events.tryEmit("${endpoint.name} (${endpoint.pin}) -> ${if (targetState) "ON" else "OFF"} via LAN $ip")
                } catch (e: Exception) {
                    Log.w(TAG, "LAN NodeMCU call failed for $ip: ${e.message}")
                    _events.tryEmit("${endpoint.name} synced to Firebase (LAN $ip unreachable)")
                }
            } else {
                // 3. Optional Cloud Function device-api dispatch
                dispatchCloudRelayQuietly(device.deviceId, endpoint.endpointId, endpoint.pin, targetState)
            }
        }
    }

    fun readAnalogSensorA0(device: Device, endpoint: Endpoint) {
        viewModelScope.launch {
            val ip = device.localIp.trim()
            if (ip.isNotBlank()) {
                try {
                    val reading = NetworkModule.createLocalNodeApi(ip).readAnalogA0()
                    val clamped = reading.rawValue.toLong().coerceIn(0L, 1023L)
                    repository.updateAnalogSensor(endpoint.endpointId, clamped, reading.unit)
                    _events.tryEmit("A0 reading from $ip: $clamped / 1023")
                    return@launch
                } catch (e: Exception) {
                    Log.w(TAG, "LAN A0 read failed for $ip: ${e.message}")
                }
            }
            // Fallback to device-api Cloud Function
            try {
                val token = Firebase.auth.currentUser?.getIdToken(false)?.await()?.token
                if (!token.isNullOrBlank()) {
                    val resp = cloudFunctionsApi.getDeviceTelemetry("Bearer $token", device.deviceId)
                    val analog = resp.analogA0?.toLong()?.coerceIn(0L, 1023L)
                    if (analog != null) {
                        repository.updateAnalogSensor(endpoint.endpointId, analog, endpoint.unit)
                        _events.tryEmit("Synced A0 telemetry from Cloud Function: $analog")
                        return@launch
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Cloud telemetry read failed: ${e.message}")
            }
            _events.tryEmit("NodeMCU IP unreachable. Showing latest Firestore A0 value (${endpoint.analogValue}).")
        }
    }

    fun deleteEndpoint(endpointId: String) {
        viewModelScope.launch {
            repository.deleteEndpoint(endpointId)
                .onFailure { _events.tryEmit(it.localizedMessage ?: "Failed to remove endpoint") }
        }
    }

    fun saveDeviceApplianceMappings(
        deviceId: String,
        existingEndpoints: List<Endpoint>,
        mappings: List<AppliancePinMapping>,
        deletedEndpointIds: List<String>,
        onComplete: () -> Unit = {},
    ) {
        val duplicatePins = mappings
            .groupingBy { it.pinCode.trim().uppercase() }
            .eachCount()
            .filterValues { it > 1 }
            .keys
        if (duplicatePins.isNotEmpty()) {
            _events.tryEmit("Duplicate pin assignment blocked: ${duplicatePins.joinToString(", ")}. Each appliance must use a unique pin.")
            return
        }

        val homeId = currentActiveHomeId.value.ifBlank { currentUserId }
        val isEsp32 = (uiState.value as? HomeUiState.Success)
            ?.devices
            ?.firstOrNull { it.deviceId == deviceId }
            ?.isEsp32 ?: false
        viewModelScope.launch {
            _isBusy.value = true
            deletedEndpointIds.distinct().forEach { epId ->
                repository.deleteEndpoint(epId)
            }

            val existingById = existingEndpoints.associateBy { it.endpointId }
            var hadFailure = false

            mappings.forEach { mapping ->
                val cleanName = mapping.applianceName.trim().ifBlank { "Smart Appliance" }
                val cleanPin = com.example.firmware.FirmwareGenerator.normalizeCanonicalPin(
                    pinCode = mapping.pinCode,
                    isEsp32 = isEsp32,
                )
                val unit = if (mapping.type == Endpoint.TYPE_ANALOG_SENSOR) "raw" else null
                val existingId = mapping.existingEndpointId
                val original = existingId?.let { existingById[it] }

                if (existingId != null && original != null) {
                    if (original.type == mapping.type) {
                        repository.updateEndpoint(
                            endpointId = existingId,
                            name = cleanName,
                            pin = cleanPin,
                            unit = unit,
                            deviceId = deviceId,
                            relayState = if (mapping.type == Endpoint.TYPE_RELAY) original.relayState else null,
                            isEsp32 = isEsp32,
                        ).onFailure { hadFailure = true }
                    } else {
                        repository.deleteEndpoint(existingId)
                        repository.createEndpoint(
                            deviceId = deviceId,
                            name = cleanName,
                            type = mapping.type,
                            pin = cleanPin,
                            relayState = false,
                            analogValue = if (mapping.type == Endpoint.TYPE_ANALOG_SENSOR) 512L else 0L,
                            unit = unit,
                            homeId = homeId,
                            isEsp32 = isEsp32,
                        ).onFailure { hadFailure = true }
                    }
                } else {
                    repository.createEndpoint(
                        deviceId = deviceId,
                        name = cleanName,
                        type = mapping.type,
                        pin = cleanPin,
                        relayState = false,
                        analogValue = if (mapping.type == Endpoint.TYPE_ANALOG_SENSOR) 512L else 0L,
                        unit = unit,
                        homeId = homeId,
                        isEsp32 = isEsp32,
                    ).onFailure { hadFailure = true }
                }
            }

            _isBusy.value = false
            if (hadFailure) {
                _events.tryEmit("Some pin mappings could not be synced to Firestore.")
            } else {
                _events.tryEmit("Saved ${mappings.size} pin mapping(s) to Firestore.")
                onComplete()
            }
        }
    }

    fun provisionBleNodeToHome(
        name: String,
        macAddress: String,
        assignedIp: String?,
        roomId: String,
    ) {
        val homeId = currentActiveHomeId.value.ifBlank { currentUserId }
        viewModelScope.launch {
            repository.createDevice(
                roomId = roomId.ifBlank { Device.UNASSIGNED },
                name = name,
                macAddress = macAddress,
                localIp = assignedIp,
                boardType = Device.BOARD_ESP32,
                status = Device.STATUS_ONLINE,
                homeId = homeId,
            ).onSuccess { deviceId ->
                repository.createEndpoint(
                    deviceId = deviceId,
                    name = "Relay Channel 1",
                    type = Endpoint.TYPE_RELAY,
                    pin = "R1",
                    relayState = false,
                    homeId = homeId,
                )
                repository.createEndpoint(
                    deviceId = deviceId,
                    name = "Analog Sensor",
                    type = Endpoint.TYPE_ANALOG_SENSOR,
                    pin = "A0",
                    analogValue = 0L,
                    unit = "raw",
                    homeId = homeId,
                )
                _events.tryEmit("ESP32 BLE node \"$name\" registered in Firestore.")
            }.onFailure {
                _events.tryEmit(it.localizedMessage ?: "Failed saving provisioned node")
            }
        }
    }

    fun linkGoogleSmartHome(authCode: String) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val token = Firebase.auth.currentUser?.getIdToken(false)?.await()?.token.orEmpty()
                val response = cloudFunctionsApi.invokeGoogleSmartHome(
                    bearerToken = "Bearer $token",
                    request = GoogleSmartHomeRequest(
                        requestId = UUID.randomUUID().toString(),
                        action = "LINK",
                        userId = currentUserId,
                        authCode = authCode.ifBlank { null },
                    )
                )
                googleHomeLinked.value = response.linked || response.status == "SUCCESS"
                _events.tryEmit(response.message.ifBlank { "Google Smart Home Cloud Function invoked." })
            } catch (e: Exception) {
                googleHomeLinked.value = false
                _events.tryEmit("google-smart-home endpoint not deployed yet (${e.localizedMessage ?: "network error"}).")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun linkAlexaSmartHome(authCode: String) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val token = Firebase.auth.currentUser?.getIdToken(false)?.await()?.token.orEmpty()
                val response = cloudFunctionsApi.invokeAlexaSmartHome(
                    bearerToken = "Bearer $token",
                    request = AlexaSmartHomeRequest(
                        directive = "LinkAccount",
                        userId = currentUserId,
                        amazonAuthCode = authCode.ifBlank { null },
                    )
                )
                alexaLinked.value = response.linked || response.status == "SUCCESS"
                _events.tryEmit(response.message.ifBlank { "Alexa Smart Home Cloud Function invoked." })
            } catch (e: Exception) {
                alexaLinked.value = false
                _events.tryEmit("alexa-smart-home endpoint not deployed yet (${e.localizedMessage ?: "network error"}).")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun sendAdminAccessRequest(note: String) {
        viewModelScope.launch {
            repository.createAdminNotification(
                type = AdminNotification.TYPE_ACCESS_REQUEST,
                title = "Home Elevation / Node Claim Request",
                message = note.ifBlank { "User requested admin assistance with node assignment." },
            ).onSuccess {
                _events.tryEmit("Request sent to Admin Notifications.")
            }.onFailure {
                _events.tryEmit(it.localizedMessage ?: "Unable to submit request")
            }
        }
    }

    private suspend fun dispatchCloudRelayQuietly(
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
                )
            )
        } catch (e: Exception) {
            Log.d(TAG, "Optional device-api Cloud Function call skipped/unavailable: ${e.message}")
        }
    }

    private companion object {
        const val TAG = "HomeVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
