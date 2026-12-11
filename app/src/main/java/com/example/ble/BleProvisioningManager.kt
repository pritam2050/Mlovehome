package com.example.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.nio.charset.StandardCharsets
import java.util.UUID

data class ScannedBleNode(
    val name: String,
    val macAddress: String,
    val rssi: Int,
    val isMyLoveHomeService: Boolean,
    val bluetoothDevice: BluetoothDevice,
)

sealed interface BleProvisioningState {
    data object Idle : BleProvisioningState
    data object Scanning : BleProvisioningState
    data class Connecting(val deviceName: String, val macAddress: String) : BleProvisioningState
    data class Connected(val deviceName: String, val macAddress: String) : BleProvisioningState
    data class SendingCredentials(val stepLabel: String) : BleProvisioningState
    data class Provisioned(
        val deviceName: String,
        val macAddress: String,
        val assignedIp: String?,
    ) : BleProvisioningState

    data class Error(val message: String) : BleProvisioningState
}

/**
 * Android BluetoothGatt / BluetoothLeScanner manager for discovering unprovisioned
 * NodeMCU (ESP8266/ESP32) nodes, pairing via BLE GATT, and writing local Wi-Fi credentials.
 */
class BleProvisioningManager(
    private val context: Context,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val bluetoothManager: BluetoothManager? =
        appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter?
        get() = bluetoothManager?.adapter

    private val _scannedNodes = MutableStateFlow<List<ScannedBleNode>>(emptyList())
    val scannedNodes: StateFlow<List<ScannedBleNode>> = _scannedNodes.asStateFlow()

    private val _state = MutableStateFlow<BleProvisioningState>(BleProvisioningState.Idle)
    val state: StateFlow<BleProvisioningState> = _state.asStateFlow()

    private var activeGatt: BluetoothGatt? = null
    private var scanTimeoutJob: Job? = null
    private var isScanning = false
    private var pendingCredentials: PendingWifiCredentials? = null
    private val writeQueue = ArrayDeque<Pair<BluetoothGattCharacteristic, ByteArray>>()
    private var isWriting = false

    private data class PendingWifiCredentials(
        val ssid: String,
        val password: String,
        val ownerUid: String,
        val firebaseApiKey: String,
        val firestoreServerUrl: String,
        val deviceName: String,
        val macAddress: String,
    )

    fun requiredPermissions(): List<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
            )
        } else {
            listOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
            )
        }
    }

    fun hasBlePermissions(): Boolean {
        return requiredPermissions().all { perm ->
            ContextCompat.checkSelfPermission(appContext, perm) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun isBluetoothAvailableAndEnabled(): Boolean {
        val adapter = bluetoothAdapter ?: return false
        return adapter.isEnabled
    }

    @SuppressLint("MissingPermission")
    fun startScan(filterByProvisioningUuid: Boolean = false) {
        if (!hasBlePermissions()) {
            _state.value = BleProvisioningState.Error("Bluetooth permissions are required to scan for NodeMCUs.")
            return
        }
        val adapter = bluetoothAdapter
        if (adapter == null) {
            _state.value = BleProvisioningState.Error("Bluetooth LE hardware is not supported on this device.")
            return
        }
        if (!adapter.isEnabled) {
            _state.value = BleProvisioningState.Error("Bluetooth is turned off. Please enable Bluetooth to scan.")
            return
        }
        val scanner: BluetoothLeScanner? = adapter.bluetoothLeScanner
        if (scanner == null) {
            _state.value = BleProvisioningState.Error("BLE Scanner unavailable on this device.")
            return
        }

        stopScan()
        _scannedNodes.value = emptyList()
        _state.value = BleProvisioningState.Scanning
        isScanning = true

        val filters = if (filterByProvisioningUuid) {
            listOf(
                ScanFilter.Builder()
                    .setServiceUuid(ParcelUuid(PROVISIONING_SERVICE_UUID))
                    .build()
            )
        } else {
            emptyList()
        }

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        try {
            scanner.startScan(filters, settings, scanCallback)
            scanTimeoutJob = scope.launch {
                delay(SCAN_DURATION_MS)
                stopScan()
            }
        } catch (e: SecurityException) {
            isScanning = false
            _state.value = BleProvisioningState.Error("Bluetooth scan permission denied: ${e.message}")
        } catch (e: Exception) {
            isScanning = false
            _state.value = BleProvisioningState.Error("Failed to start BLE scan: ${e.localizedMessage}")
        }
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        scanTimeoutJob?.cancel()
        scanTimeoutJob = null
        if (!isScanning) return
        isScanning = false
        if (!hasBlePermissions()) return
        try {
            bluetoothAdapter?.bluetoothLeScanner?.stopScan(scanCallback)
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping BLE scan: ${e.message}")
        }
        if (_state.value is BleProvisioningState.Scanning) {
            _state.value = BleProvisioningState.Idle
        }
    }

    @SuppressLint("MissingPermission")
    fun connectAndProvision(
        node: ScannedBleNode,
        wifiSsid: String,
        wifiPassword: String,
        ownerUid: String,
        firebaseApiKey: String = "",
        firestoreServerUrl: String = "",
    ) {
        if (!hasBlePermissions()) {
            _state.value = BleProvisioningState.Error("Bluetooth connect permission missing.")
            return
        }
        if (wifiSsid.isBlank()) {
            _state.value = BleProvisioningState.Error("Wi-Fi SSID cannot be empty.")
            return
        }
        stopScan()
        disconnect()

        pendingCredentials = PendingWifiCredentials(
            ssid = wifiSsid.trim(),
            password = wifiPassword,
            ownerUid = ownerUid,
            firebaseApiKey = firebaseApiKey.trim(),
            firestoreServerUrl = firestoreServerUrl.trim(),
            deviceName = node.name,
            macAddress = node.macAddress,
        )
        _state.value = BleProvisioningState.Connecting(node.name, node.macAddress)

        try {
            activeGatt = node.bluetoothDevice.connectGatt(
                appContext,
                false,
                gattCallback,
                BluetoothDevice.TRANSPORT_LE,
            )
        } catch (e: SecurityException) {
            _state.value = BleProvisioningState.Error("BLE connection permission denied: ${e.message}")
        } catch (e: Exception) {
            _state.value = BleProvisioningState.Error("Failed to open GATT connection: ${e.localizedMessage}")
        }
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        writeQueue.clear()
        isWriting = false
        val gatt = activeGatt
        activeGatt = null
        if (gatt != null && hasBlePermissions()) {
            try {
                gatt.disconnect()
                gatt.close()
            } catch (e: Exception) {
                Log.w(TAG, "Error closing GATT: ${e.message}")
            }
        }
    }

    fun resetState() {
        stopScan()
        disconnect()
        pendingCredentials = null
        _state.value = BleProvisioningState.Idle
    }

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val rawName = try {
                device.name ?: result.scanRecord?.deviceName
            } catch (_: SecurityException) {
                null
            }
            val displayName = rawName?.takeIf { it.isNotBlank() } ?: "ESP/NodeMCU Node"
            val serviceUuids = result.scanRecord?.serviceUuids.orEmpty()
            val matchesService = serviceUuids.any { it.uuid == PROVISIONING_SERVICE_UUID }
            val matchesPrefix = rawName != null && (
                rawName.contains("MyLoveHome", ignoreCase = true) ||
                    rawName.contains("NodeMCU", ignoreCase = true) ||
                    rawName.contains("ESP", ignoreCase = true)
                )

            val entry = ScannedBleNode(
                name = displayName,
                macAddress = device.address ?: "00:00:00:00:00:00",
                rssi = result.rssi,
                isMyLoveHomeService = matchesService || matchesPrefix,
                bluetoothDevice = device,
            )

            _scannedNodes.update { current ->
                val filtered = current.filterNot { it.macAddress == entry.macAddress }
                (filtered + entry).sortedByDescending { it.isMyLoveHomeService }
            }
        }

        override fun onScanFailed(errorCode: Int) {
            isScanning = false
            _state.value = BleProvisioningState.Error("BLE scan failed with code $errorCode")
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            val creds = pendingCredentials
            if (status != BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_DISCONNECTED) {
                _state.value = BleProvisioningState.Error("GATT disconnected unexpectedly (status=$status)")
                disconnect()
                return
            }

            if (newState == BluetoothProfile.STATE_CONNECTED) {
                val name = creds?.deviceName ?: "NodeMCU"
                val mac = creds?.macAddress ?: gatt.device.address
                _state.value = BleProvisioningState.Connected(name, mac)
                gatt.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                if (_state.value !is BleProvisioningState.Provisioned &&
                    _state.value !is BleProvisioningState.Error
                ) {
                    _state.value = BleProvisioningState.Idle
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _state.value = BleProvisioningState.Error("GATT service discovery failed ($status)")
                disconnect()
                return
            }
            val service = gatt.getService(PROVISIONING_SERVICE_UUID)
            if (service == null) {
                _state.value = BleProvisioningState.Error(
                    "MyLoveHome provisioning GATT service ($PROVISIONING_SERVICE_UUID) not found on device."
                )
                disconnect()
                return
            }

            val ssidChar = service.getCharacteristic(CHAR_WIFI_SSID_UUID)
            val passChar = service.getCharacteristic(CHAR_WIFI_PASS_UUID)
            val tokenChar = service.getCharacteristic(CHAR_OWNER_UID_UUID)
            val apiKeyChar = service.getCharacteristic(CHAR_FIREBASE_API_KEY_UUID)
            val serverUrlChar = service.getCharacteristic(CHAR_FIRESTORE_URL_UUID)
            val statusChar = service.getCharacteristic(CHAR_STATUS_UUID)
            val creds = pendingCredentials

            if (ssidChar == null || passChar == null || creds == null) {
                _state.value = BleProvisioningState.Error("Required Wi-Fi GATT characteristics missing on NodeMCU.")
                disconnect()
                return
            }

            if (statusChar != null) {
                gatt.setCharacteristicNotification(statusChar, true)
                val cccd = statusChar.getDescriptor(CCCD_UUID)
                if (cccd != null) {
                    writeDescriptorCompat(gatt, cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                }
            }

            writeQueue.clear()
            writeQueue.addLast(ssidChar to creds.ssid.toByteArray(StandardCharsets.UTF_8))
            writeQueue.addLast(passChar to creds.password.toByteArray(StandardCharsets.UTF_8))
            if (tokenChar != null) {
                writeQueue.addLast(tokenChar to creds.ownerUid.toByteArray(StandardCharsets.UTF_8))
            }
            if (apiKeyChar != null && creds.firebaseApiKey.isNotBlank()) {
                writeQueue.addLast(apiKeyChar to creds.firebaseApiKey.toByteArray(StandardCharsets.UTF_8))
            }
            if (serverUrlChar != null && creds.firestoreServerUrl.isNotBlank()) {
                writeQueue.addLast(serverUrlChar to creds.firestoreServerUrl.toByteArray(StandardCharsets.UTF_8))
            }

            _state.value = BleProvisioningState.SendingCredentials("Transmitting Wi-Fi & Firebase config...")
            processNextWrite(gatt)
        }

        @SuppressLint("MissingPermission")
        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            isWriting = false
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _state.value = BleProvisioningState.Error(
                    "Failed writing characteristic ${characteristic.uuid} (status=$status)"
                )
                disconnect()
                return
            }
            if (writeQueue.isNotEmpty()) {
                processNextWrite(gatt)
            } else {
                val creds = pendingCredentials
                val statusChar = gatt.getService(PROVISIONING_SERVICE_UUID)
                    ?.getCharacteristic(CHAR_STATUS_UUID)
                if (statusChar != null) {
                    _state.value = BleProvisioningState.SendingCredentials("Waiting for NodeMCU Wi-Fi IP assignment...")
                    gatt.readCharacteristic(statusChar)
                } else {
                    _state.value = BleProvisioningState.Provisioned(
                        deviceName = creds?.deviceName ?: "NodeMCU",
                        macAddress = creds?.macAddress ?: gatt.device.address,
                        assignedIp = null,
                    )
                    disconnect()
                }
            }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (status == BluetoothGatt.GATT_SUCCESS && characteristic.uuid == CHAR_STATUS_UUID) {
                @Suppress("DEPRECATION")
                val payload = characteristic.value?.toString(StandardCharsets.UTF_8).orEmpty()
                handleStatusPayload(gatt, payload)
            }
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            if (status == BluetoothGatt.GATT_SUCCESS && characteristic.uuid == CHAR_STATUS_UUID) {
                handleStatusPayload(gatt, value.toString(StandardCharsets.UTF_8))
            }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            if (characteristic.uuid == CHAR_STATUS_UUID) {
                @Suppress("DEPRECATION")
                val payload = characteristic.value?.toString(StandardCharsets.UTF_8).orEmpty()
                handleStatusPayload(gatt, payload)
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (characteristic.uuid == CHAR_STATUS_UUID) {
                handleStatusPayload(gatt, value.toString(StandardCharsets.UTF_8))
            }
        }
    }

    private fun handleStatusPayload(gatt: BluetoothGatt, payload: String) {
        val creds = pendingCredentials
        val ip = payload.removePrefix("OK:").trim().takeIf { it.isNotBlank() && it != "PENDING" }
        _state.value = BleProvisioningState.Provisioned(
            deviceName = creds?.deviceName ?: "NodeMCU",
            macAddress = creds?.macAddress ?: gatt.device.address,
            assignedIp = ip,
        )
        disconnect()
    }

    @SuppressLint("MissingPermission")
    private fun processNextWrite(gatt: BluetoothGatt) {
        if (isWriting) return
        val next = writeQueue.removeFirstOrNull() ?: return
        val (characteristic, payload) = next
        isWriting = true

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(
                characteristic,
                payload,
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            )
        } else {
            @Suppress("DEPRECATION")
            characteristic.value = payload
            @Suppress("DEPRECATION")
            characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(characteristic)
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeDescriptorCompat(
        gatt: BluetoothGatt,
        descriptor: BluetoothGattDescriptor,
        value: ByteArray,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(descriptor, value)
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = value
            @Suppress("DEPRECATION")
            gatt.writeDescriptor(descriptor)
        }
    }

    companion object {
        private const val TAG = "BleProvisioningMgr"
        private const val SCAN_DURATION_MS = 15_000L

        // Custom 128-bit UUIDs matching the MyLoveHome NodeMCU BLE provisioning firmware
        val PROVISIONING_SERVICE_UUID: UUID = UUID.fromString("0000FE50-0000-1000-8000-00805F9B34FB")
        val CHAR_WIFI_SSID_UUID: UUID = UUID.fromString("0000FE51-0000-1000-8000-00805F9B34FB")
        val CHAR_WIFI_PASS_UUID: UUID = UUID.fromString("0000FE52-0000-1000-8000-00805F9B34FB")
        val CHAR_OWNER_UID_UUID: UUID = UUID.fromString("0000FE53-0000-1000-8000-00805F9B34FB")
        val CHAR_STATUS_UUID: UUID = UUID.fromString("0000FE54-0000-1000-8000-00805F9B34FB")
        val CHAR_FIREBASE_API_KEY_UUID: UUID = UUID.fromString("0000FE55-0000-1000-8000-00805F9B34FB")
        val CHAR_FIRESTORE_URL_UUID: UUID = UUID.fromString("0000FE56-0000-1000-8000-00805F9B34FB")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")
    }
}
