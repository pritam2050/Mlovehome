package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiFind
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ble.BleProvisioningState
import com.example.ble.ScannedBleNode
import com.example.data.firebase.ActiveFirebaseConfig
import com.example.data.model.Device
import com.example.data.model.Room
import com.example.firmware.BoardType
import com.example.firmware.FirmwareGenerator
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MintOnline
import com.example.ui.viewmodel.DeviceOnboardingViewModel
import com.example.ui.viewmodel.OnboardingNavigationEvent
import com.example.ui.viewmodel.WifiApNode
import com.example.ui.viewmodel.WifiOnboardingState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddDeviceBottomSheet(
    viewModel: DeviceOnboardingViewModel,
    rooms: List<Room>,
    currentUserId: String,
    activeHomeId: String = currentUserId,
    defaultRoomId: String?,
    onDismiss: () -> Unit,
    onNavigateToPinConfig: (deviceId: String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    LaunchedEffect(viewModel) {
        viewModel.navigationEvents.collect { event ->
            when (event) {
                is OnboardingNavigationEvent.OpenPinConfiguration -> {
                    onDismiss()
                    onNavigateToPinConfig(event.deviceId)
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        AddDeviceScreen(
            viewModel = viewModel,
            rooms = rooms,
            currentUserId = currentUserId,
            activeHomeId = activeHomeId,
            defaultRoomId = defaultRoomId,
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddDeviceScreen(
    viewModel: DeviceOnboardingViewModel,
    rooms: List<Room>,
    currentUserId: String,
    activeHomeId: String = currentUserId,
    defaultRoomId: String?,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val bleNodes by viewModel.bleNodes.collectAsStateWithLifecycle()
    val bleState by viewModel.bleState.collectAsStateWithLifecycle()

    var showEsp8266GuideDialog by remember { mutableStateOf(false) }
    var selectedRoomId by remember(defaultRoomId, rooms) {
        mutableStateOf(defaultRoomId ?: rooms.firstOrNull()?.roomId ?: Device.UNASSIGNED)
    }
    var deviceName by remember(uiState.selectedBoard) {
        mutableStateOf(
            if (uiState.selectedBoard == BoardType.ESP32) "ESP32 Smart Hub" else "NodeMCU ESP8266"
        )
    }
    var useHappyHomeAp by remember { mutableStateOf(true) }
    var manualMac by remember { mutableStateOf("") }
    var manualIp by remember { mutableStateOf("") }
    var showManualEntry by remember { mutableStateOf(false) }

    // Modern Android 12+ Runtime Permission Launcher
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshPermissions()
        if (uiState.selectedBoard == BoardType.ESP32 && !useHappyHomeAp) {
            viewModel.startEsp32BleScan(filterMyLoveHomeOnly = false)
        } else {
            viewModel.startEsp8266WifiScan()
        }
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = "Smart Node Onboarding",
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            text = "Choose your microcontroller architecture to launch BLE or Wi-Fi SoftAP provisioning.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Step 1: Hardware Selection (ESP32 vs ESP8266)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BoardType.entries.forEach { board ->
                val isSelected = uiState.selectedBoard == board
                Surface(
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                    },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .weight(1f)
                        .border(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                            shape = RoundedCornerShape(16.dp),
                        )
                        .clip(RoundedCornerShape(16.dp))
                        .clickable {
                            viewModel.selectBoard(board)
                            if (board == BoardType.ESP8266 && !uiState.esp8266SetupConfirmed) {
                                showEsp8266GuideDialog = true
                            }
                        }
                        .testTag("select_board_${board.id.lowercase()}"),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = if (board == BoardType.ESP32) Icons.Filled.Memory else Icons.Filled.DeveloperBoard,
                            contentDescription = null,
                            tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                        )
                        Text(
                            text = board.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = board.provisioningTransport,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // Permission Gate Banner
        if (!uiState.hasPermissions) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Nearby Bluetooth & Wi-Fi Permissions Required",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Android 12+ requires BLUETOOTH_SCAN, BLUETOOTH_CONNECT, and ACCESS_FINE_LOCATION to discover microcontrollers.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button(
                        onClick = {
                            permissionLauncher.launch(viewModel.requiredPermissions().toTypedArray())
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("onboarding_grant_permissions_button"),
                    ) {
                        Text("Grant Permissions")
                    }
                }
            }
        }

        // Room selector
        if (rooms.isNotEmpty()) {
            Text("Target Room", style = MaterialTheme.typography.labelLarge)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                rooms.forEach { room ->
                    FilterChip(
                        selected = selectedRoomId == room.roomId,
                        onClick = { selectedRoomId = room.roomId },
                        label = { Text(room.name) },
                    )
                }
            }
        }

        OutlinedTextField(
            value = deviceName,
            onValueChange = { deviceName = it },
            label = { Text("Node Friendly Name") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("onboarding_device_name_input"),
        )

        // Error Banner
        AnimatedVisibility(visible = uiState.errorMessage != null) {
            Surface(
                color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = uiState.errorMessage.orEmpty(),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        // Board-Specific Onboarding Flow
        if (uiState.selectedBoard == BoardType.ESP32) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = useHappyHomeAp,
                    onClick = { useHappyHomeAp = true },
                    label = { Text("HappyHome-Setup AP") },
                    modifier = Modifier.testTag("esp32_mode_ap"),
                )
                FilterChip(
                    selected = !useHappyHomeAp,
                    onClick = { useHappyHomeAp = false },
                    label = { Text("BLE GATT") },
                    modifier = Modifier.testTag("esp32_mode_ble"),
                )
            }

            if (useHappyHomeAp) {
                Esp8266WifiOnboardingSection(
                    wifiState = uiState.wifiState,
                    accessPoints = uiState.wifiAccessPoints,
                    selectedAp = uiState.selectedWifiAp,
                    hasPermissions = uiState.hasPermissions,
                    isSaving = uiState.isSavingDevice,
                    deviceName = deviceName,
                    isEsp32HappyHomeAp = true,
                    activeFirebaseConfig = uiState.activeFirebaseConfig,
                    firebaseConfigError = uiState.firebaseConfigError,
                    onShowBoilerplateDialog = { showEsp8266GuideDialog = true },
                    onScanWifi = {
                        if (!uiState.hasPermissions) {
                            permissionLauncher.launch(viewModel.requiredPermissions().toTypedArray())
                        } else {
                            viewModel.startEsp8266WifiScan()
                        }
                    },
                    onSelectAp = viewModel::selectWifiAp,
                    onConnectAndProvision = { apSsid, apPass, homeSsid, homePass, apiKey, serverUrl ->
                        viewModel.connectToEsp8266HotspotAndProvision(
                            hotspotSsid = apSsid,
                            hotspotPass = apPass,
                            homeWifiSsid = homeSsid,
                            homeWifiPass = homePass,
                            deviceName = deviceName,
                            apiKey = apiKey,
                            serverUrl = serverUrl,
                        )
                    },
                    onDirectProvisionConnectedAp = { apSsid, homeSsid, homePass, apiKey, serverUrl ->
                        viewModel.provisionAlreadyConnectedAp(
                            hotspotSsid = apSsid,
                            homeWifiSsid = homeSsid,
                            homeWifiPass = homePass,
                            deviceName = deviceName,
                            apiKey = apiKey,
                            serverUrl = serverUrl,
                        )
                    },
                    onAddProvisionedNode = { mac, ip ->
                        viewModel.registerDeviceInFirestore(
                            name = deviceName,
                            macAddress = mac,
                            localIp = ip,
                            roomId = selectedRoomId,
                            boardType = BoardType.ESP32,
                            homeId = activeHomeId,
                        )
                    },
                )
            } else {
                Esp32BleOnboardingSection(
                    bleNodes = bleNodes,
                    bleState = bleState,
                    hasPermissions = uiState.hasPermissions,
                    isSaving = uiState.isSavingDevice,
                    onRequestScan = { filterUuid ->
                        if (!uiState.hasPermissions) {
                            permissionLauncher.launch(viewModel.requiredPermissions().toTypedArray())
                        } else {
                            viewModel.startEsp32BleScan(filterUuid)
                        }
                    },
                    onStopScan = viewModel::stopEsp32BleScan,
                    onPairAndSend = { node, ssid, pass ->
                        viewModel.pairAndProvisionEsp32(node, ssid, pass, currentUserId)
                    },
                    onAddProvisionedNode = { mac, ip ->
                        viewModel.registerDeviceInFirestore(
                            name = deviceName,
                            macAddress = mac,
                            localIp = ip,
                            roomId = selectedRoomId,
                            boardType = BoardType.ESP32,
                            homeId = activeHomeId,
                        )
                    },
                )
            }
        } else {
            Esp8266WifiOnboardingSection(
                wifiState = uiState.wifiState,
                accessPoints = uiState.wifiAccessPoints,
                selectedAp = uiState.selectedWifiAp,
                hasPermissions = uiState.hasPermissions,
                isSaving = uiState.isSavingDevice,
                deviceName = deviceName,
                isEsp32HappyHomeAp = false,
                activeFirebaseConfig = uiState.activeFirebaseConfig,
                firebaseConfigError = uiState.firebaseConfigError,
                onShowBoilerplateDialog = { showEsp8266GuideDialog = true },
                onScanWifi = {
                    if (!uiState.hasPermissions) {
                        permissionLauncher.launch(viewModel.requiredPermissions().toTypedArray())
                    } else {
                        viewModel.startEsp8266WifiScan()
                    }
                },
                onSelectAp = viewModel::selectWifiAp,
                onConnectAndProvision = { apSsid, apPass, homeSsid, homePass, apiKey, serverUrl ->
                    viewModel.connectToEsp8266HotspotAndProvision(
                        hotspotSsid = apSsid,
                        hotspotPass = apPass,
                        homeWifiSsid = homeSsid,
                        homeWifiPass = homePass,
                        deviceName = deviceName,
                        apiKey = apiKey,
                        serverUrl = serverUrl,
                    )
                },
                onDirectProvisionConnectedAp = { apSsid, homeSsid, homePass, apiKey, serverUrl ->
                    viewModel.provisionAlreadyConnectedAp(
                        hotspotSsid = apSsid,
                        homeWifiSsid = homeSsid,
                        homeWifiPass = homePass,
                        deviceName = deviceName,
                        apiKey = apiKey,
                        serverUrl = serverUrl,
                    )
                },
                onAddProvisionedNode = { mac, ip ->
                    viewModel.registerDeviceInFirestore(
                        name = deviceName,
                        macAddress = mac,
                        localIp = ip,
                        roomId = selectedRoomId,
                        boardType = BoardType.ESP8266,
                        homeId = activeHomeId,
                    )
                },
            )
        }

        HorizontalDivider()

        // Optional Direct/Manual Registration Path (allows continuing directly to Pin Mapping)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Already flashed? Manual MAC Registration",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
                onClick = { showManualEntry = !showManualEntry },
                modifier = Modifier.testTag("toggle_manual_onboarding"),
            ) {
                Text(if (showManualEntry) "Hide" else "Quick Add")
            }
        }

        AnimatedVisibility(visible = showManualEntry) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = manualMac,
                    onValueChange = { manualMac = it },
                    label = { Text("Node MAC Address") },
                    placeholder = { Text("AA:BB:CC:DD:EE:01") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("manual_mac_input"),
                )
                OutlinedTextField(
                    value = manualIp,
                    onValueChange = { manualIp = it },
                    label = { Text("Local LAN IP (Optional)") },
                    placeholder = { Text("192.168.1.45") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = {
                        viewModel.registerDeviceInFirestore(
                            name = deviceName,
                            macAddress = manualMac.ifBlank { "AA:BB:CC:DD:EE:01" },
                            localIp = manualIp,
                            roomId = selectedRoomId,
                            boardType = uiState.selectedBoard,
                            homeId = activeHomeId,
                        )
                    },
                    enabled = !uiState.isSavingDevice,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("manual_add_device_button"),
                ) {
                    Text(if (uiState.isSavingDevice) "Saving..." else "Add & Configure Pins")
                }
            }
        }
    }

    if (showEsp8266GuideDialog) {
        Esp8266SetupInstructionDialog(
            boardType = uiState.selectedBoard,
            onDismiss = {
                viewModel.confirmEsp8266Flashed()
                showEsp8266GuideDialog = false
            },
        )
    }
}

@Composable
private fun Esp32BleOnboardingSection(
    bleNodes: List<ScannedBleNode>,
    bleState: BleProvisioningState,
    hasPermissions: Boolean,
    isSaving: Boolean,
    onRequestScan: (filterUuid: Boolean) -> Unit,
    onStopScan: () -> Unit,
    onPairAndSend: (ScannedBleNode, String, String) -> Unit,
    onAddProvisionedNode: (mac: String, ip: String?) -> Unit,
) {
    var filterMyLoveHomeOnly by remember { mutableStateOf(false) }
    var selectedNode by remember { mutableStateOf<ScannedBleNode?>(null) }
    var wifiSsid by remember { mutableStateOf("") }
    var wifiPass by remember { mutableStateOf("") }
    var showPass by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Switch(
                    checked = filterMyLoveHomeOnly,
                    onCheckedChange = { filterMyLoveHomeOnly = it },
                )
                Text("Filter 0xFE50", style = MaterialTheme.typography.bodyMedium)
            }
            Button(
                onClick = {
                    if (bleState is BleProvisioningState.Scanning) onStopScan()
                    else {
                        selectedNode = null
                        onRequestScan(filterMyLoveHomeOnly)
                    }
                },
                modifier = Modifier.testTag("esp32_ble_scan_button"),
            ) {
                Icon(Icons.Filled.Bluetooth, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    when {
                        !hasPermissions -> "Allow & Scan"
                        bleState is BleProvisioningState.Scanning -> "Stop Scan"
                        else -> "Scan ESP32 BLE"
                    }
                )
            }
        }

        when (bleState) {
            is BleProvisioningState.Scanning -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("Scanning nearby ESP32 BLE broadcasters...", style = MaterialTheme.typography.bodyMedium)
                }
            }

            is BleProvisioningState.Connecting,
            is BleProvisioningState.Connected,
            is BleProvisioningState.SendingCredentials -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("Pairing & writing Wi-Fi credentials over GATT...", style = MaterialTheme.typography.bodyMedium)
                }
            }

            is BleProvisioningState.Provisioned -> {
                Surface(
                    color = MintOnline.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MintOnline)
                            Text("ESP32 Wi-Fi Provisioned!", style = MaterialTheme.typography.titleMedium)
                        }
                        Text(
                            text = "MAC: ${bleState.macAddress}${bleState.assignedIp?.let { " • IP: $it" } ?: ""}",
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Button(
                            onClick = { onAddProvisionedNode(bleState.macAddress, bleState.assignedIp) },
                            enabled = !isSaving,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("esp32_add_button"),
                        ) {
                            Text(if (isSaving) "Adding..." else "Add ESP32 & Map Pins")
                        }
                    }
                }
            }

            is BleProvisioningState.Error -> {
                Surface(
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = bleState.message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            BleProvisioningState.Idle -> Unit
        }

        val activeNode = selectedNode
        if (activeNode == null) {
            if (bleNodes.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    bleNodes.forEach { node ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { selectedNode = node },
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column {
                                    Text(node.name, style = MaterialTheme.typography.titleMedium)
                                    Text(node.macAddress, style = MaterialTheme.typography.labelSmall)
                                }
                                Text("${node.rssi} dBm", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        } else {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Selected: ${activeNode.name}", style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = { selectedNode = null }) { Text("Change") }
                    }
                    OutlinedTextField(
                        value = wifiSsid,
                        onValueChange = { wifiSsid = it },
                        label = { Text("Home Wi-Fi SSID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = wifiPass,
                        onValueChange = { wifiPass = it },
                        label = { Text("Home Wi-Fi Password") },
                        singleLine = true,
                        visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPass = !showPass }) {
                                Icon(
                                    imageVector = if (showPass) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = "Toggle password visibility",
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = { onPairAndSend(activeNode, wifiSsid, wifiPass) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Pair & Send Wi-Fi Credentials")
                    }
                }
            }
        }
    }
}

@Composable
private fun Esp8266WifiOnboardingSection(
    wifiState: WifiOnboardingState,
    accessPoints: List<WifiApNode>,
    selectedAp: WifiApNode?,
    hasPermissions: Boolean,
    isSaving: Boolean,
    deviceName: String,
    isEsp32HappyHomeAp: Boolean,
    activeFirebaseConfig: ActiveFirebaseConfig?,
    firebaseConfigError: String?,
    onShowBoilerplateDialog: () -> Unit,
    onScanWifi: () -> Unit,
    onSelectAp: (WifiApNode) -> Unit,
    onConnectAndProvision: (
        apSsid: String,
        apPass: String,
        homeSsid: String,
        homePass: String,
        apiKey: String,
        serverUrl: String,
    ) -> Unit,
    onDirectProvisionConnectedAp: (
        apSsid: String,
        homeSsid: String,
        homePass: String,
        apiKey: String,
        serverUrl: String,
    ) -> Unit,
    onAddProvisionedNode: (mac: String, ip: String?) -> Unit,
) {
    var apPassword by remember(isEsp32HappyHomeAp) { mutableStateOf("") }
    var homeWifiSsid by remember { mutableStateOf("") }
    var homeWifiPass by remember { mutableStateOf("") }
    var showHomeWifiPass by remember { mutableStateOf(false) }
    var apiKey by remember(activeFirebaseConfig?.apiKey) {
        mutableStateOf(activeFirebaseConfig?.apiKey.orEmpty())
    }
    var serverUrl by remember { mutableStateOf("") }

    val boardLabel = if (isEsp32HappyHomeAp) "ESP32 (${FirmwareGenerator.SETUP_AP_SSID})" else "ESP8266"

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(
            onClick = onShowBoilerplateDialog,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("esp8266_boilerplate_button"),
        ) {
            Icon(Icons.Filled.Code, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                if (isEsp32HappyHomeAp) "View ESP32 Setup Sketch (Port 80 AP)"
                else "View ESP8266 Arduino IDE Setup Sketch"
            )
        }
        if (isEsp32HappyHomeAp) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "Flash the MyLoveHome sketch first, then power on your ESP32 (or hold GPIO 23 LOW for 1s) so it starts \"${FirmwareGenerator.SETUP_AP_SSID}\" on http://192.168.4.1:80.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        Button(
            onClick = onScanWifi,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("esp8266_wifi_scan_button"),
        ) {
            Icon(Icons.Filled.WifiFind, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                if (hasPermissions) "Scan for $boardLabel AP"
                else "Grant Location & Scan Wi-Fi"
            )
        }

        when (wifiState) {
            is WifiOnboardingState.Scanning -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("Scanning nearby Wi-Fi hotspots...", style = MaterialTheme.typography.bodyMedium)
                }
            }

            is WifiOnboardingState.ConnectingHotspot -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("Connecting to ${wifiState.ssid} AP...", style = MaterialTheme.typography.bodyMedium)
                }
            }

            is WifiOnboardingState.ConnectedHotspot -> {
                Text(
                    text = "Connected to ${wifiState.ssid}. Posting JSON config to http://192.168.4.1/config...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }

            is WifiOnboardingState.Provisioned -> {
                Surface(
                    color = MintOnline.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MintOnline)
                            Text(
                                text = if (isEsp32HappyHomeAp) "ESP32 Provisioned via ${FirmwareGenerator.SETUP_AP_SSID}!" else "ESP8266 Provisioned!",
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        Text(
                            text = "Node: $deviceName • MAC: ${wifiState.macAddress}",
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Button(
                            onClick = { onAddProvisionedNode(wifiState.macAddress, wifiState.localIp) },
                            enabled = !isSaving,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("esp8266_add_button"),
                        ) {
                            Text(if (isSaving) "Adding..." else "Add NodeMCU & Map Pins")
                        }
                    }
                }
            }

            is WifiOnboardingState.Error -> {
                Surface(
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = wifiState.message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            WifiOnboardingState.Idle -> Unit
        }

        if (accessPoints.isNotEmpty()) {
            Text("Detected Wi-Fi Hotspots", style = MaterialTheme.typography.labelLarge)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                accessPoints.take(6).forEach { ap ->
                    val isPicked = selectedAp?.ssid == ap.ssid
                    Surface(
                        color = if (isPicked) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onSelectAp(ap) },
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Filled.Wifi, contentDescription = null, modifier = Modifier.size(18.dp))
                                Column {
                                    Text(ap.ssid, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        text = if (ap.isEspHotspot) "Setup Hotspot • ${ap.bssid}" else ap.bssid,
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            }
                            Text("${ap.rssi} dBm", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }

        if (selectedAp != null) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Provision ${selectedAp.ssid}", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = apPassword,
                        onValueChange = { apPassword = it },
                        label = { Text("AP Passkey (Blank for Open ${FirmwareGenerator.SETUP_AP_SSID})") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = homeWifiSsid,
                        onValueChange = { homeWifiSsid = it },
                        label = { Text("Home 2.4GHz Wi-Fi SSID") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ap_home_ssid_input"),
                    )
                    OutlinedTextField(
                        value = homeWifiPass,
                        onValueChange = { homeWifiPass = it },
                        label = { Text("Home Wi-Fi Password") },
                        singleLine = true,
                        visualTransformation = if (showHomeWifiPass) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showHomeWifiPass = !showHomeWifiPass }) {
                                Icon(
                                    imageVector = if (showHomeWifiPass) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = "Toggle password visibility",
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ap_home_pass_input"),
                    )
                    if (firebaseConfigError != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = firebaseConfigError,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                    }
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = { Text("Firebase Web API Key (from google-services.json)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ap_api_key_input"),
                    )
                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = { serverUrl = it },
                        label = { Text("Custom Server URL (Optional — defaults to active Firestore REST)") },
                        placeholder = {
                            Text(
                                activeFirebaseConfig?.defaultFirestoreNodeUrl("<nodeId>")
                                    ?: "Connect Firebase in Android Studio (Tools -> Firebase)"
                            )
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ap_server_url_input"),
                    )
                    Button(
                        onClick = {
                            onConnectAndProvision(
                                selectedAp.ssid,
                                apPassword,
                                homeWifiSsid,
                                homeWifiPass,
                                apiKey,
                                serverUrl,
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("esp8266_connect_provision_button"),
                    ) {
                        Text("Connect AP & Send /config")
                    }
                    OutlinedButton(
                        onClick = {
                            onDirectProvisionConnectedAp(
                                selectedAp.ssid,
                                homeWifiSsid,
                                homeWifiPass,
                                apiKey,
                                serverUrl,
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("esp_direct_provision_connected_ap_button"),
                    ) {
                        Text("Already Connected in Settings? Send /config")
                    }
                }
            }
        }
    }
}

@Composable
fun Esp8266SetupInstructionDialog(
    boardType: BoardType = BoardType.ESP8266,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val isEsp32 = boardType == BoardType.ESP32
    val boilerplate = remember(boardType) {
        if (isEsp32) FirmwareGenerator.esp32CaptivePortalBoilerplate()
        else FirmwareGenerator.esp8266CaptivePortalBoilerplate()
    }
    var copied by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (isEsp32) "Flash ESP32 Setup Sketch (Port 80)"
                else "Flash ESP8266 Setup Sketch First"
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (isEsp32) {
                        "1. Open Arduino IDE and select ESP32 Dev Module (install ArduinoJson v6).\n" +
                            "2. Flash this setup sketch (or the full sketch from Firmware Viewer) via USB.\n" +
                            "3. Confirm Serial Monitor (115200) prints: HTTP Server listening on http://192.168.4.1:80."
                    } else {
                        "1. Open Arduino IDE and select NodeMCU 1.0 (ESP-12E) with ArduinoJson v6.\n" +
                            "2. Flash this boilerplate captive portal sketch via USB.\n" +
                            "3. Confirm Serial Monitor (115200) prints: HTTP Server listening on http://192.168.4.1:80."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.background)
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(10.dp),
                ) {
                    Text(
                        text = boilerplate,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                OutlinedButton(
                    onClick = {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(
                            ClipData.newPlainText("${boardType.displayName} Captive Portal", boilerplate)
                        )
                        copied = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (copied) "Copied Setup Sketch!" else "Copy Arduino C++ Sketch")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier.testTag("confirm_esp8266_flashed_button"),
            ) {
                Text("Flashed — Continue")
            }
        },
    )
}
