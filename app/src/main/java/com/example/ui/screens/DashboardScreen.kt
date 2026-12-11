package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Group
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ble.BleProvisioningManager
import com.example.data.model.Device
import com.example.data.remote.DeviceConnectionMode
import com.example.ui.components.BluetoothDialog
import com.example.ui.components.CloudSettingsDialog
import com.example.ui.components.DeviceCard
import com.example.ui.components.DeviceManageDialog
import com.example.ui.components.RoomFilter
import com.example.ui.components.StatsBar
import com.example.ui.components.roomIconForName
import com.example.ui.viewmodel.DeviceControlUiState
import com.example.ui.viewmodel.DeviceOnboardingViewModel
import com.example.ui.viewmodel.EndpointDraft
import com.example.ui.viewmodel.HomeUiState
import kotlinx.coroutines.flow.SharedFlow

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
    uiState: HomeUiState,
    controlUiState: DeviceControlUiState,
    onboardingViewModel: DeviceOnboardingViewModel,
    currentUserId: String,
    isAdminUser: Boolean,
    canManageFamily: Boolean,
    isBusy: Boolean,
    events: SharedFlow<String>,
    controlEvents: SharedFlow<String>,
    onSelectRoom: (String?) -> Unit,
    onCreateRoom: (name: String, icon: String) -> Unit,
    onToggleLocalIp: (Boolean) -> Unit,
    onSaveDevice: (
        editingDevice: Device?,
        name: String,
        macAddress: String,
        localIp: String?,
        roomId: String,
        status: String,
        newEndpoints: List<EndpointDraft>,
    ) -> Unit,
    onDeleteDevice: (Device, List<com.example.data.model.Endpoint>) -> Unit,
    onToggleRelay: (Device, com.example.data.model.Endpoint) -> Unit,
    onReadAnalogA0: (Device, com.example.data.model.Endpoint) -> Unit,
    onDeleteEndpoint: (String) -> Unit,
    onProvisionBleNode: (name: String, macAddress: String, assignedIp: String?, roomId: String) -> Unit,
    onLinkGoogleHome: (String) -> Unit,
    onLinkAlexa: (String) -> Unit,
    onRequestAdminSupport: (String) -> Unit,
    onOpenPinConfig: (deviceId: String) -> Unit,
    onOpenCodeViewer: (deviceId: String) -> Unit,
    onOpenProfile: () -> Unit,
    onOpenFamilyManagement: () -> Unit,
    onOpenAdminConsole: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val bleManager = remember(context) { BleProvisioningManager(context) }

    var showOnboardingSheet by remember { mutableStateOf(false) }
    var showDeviceManageSheet by remember { mutableStateOf(false) }
    var editingDevice by remember { mutableStateOf<Device?>(null) }
    var showBleDialog by remember { mutableStateOf(false) }
    var showCloudDialog by remember { mutableStateOf(false) }
    var showNewRoomDialog by remember { mutableStateOf(false) }

    LaunchedEffect(events) {
        events.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    LaunchedEffect(controlEvents) {
        controlEvents.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = "NodeMCU Smart Hub",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                },
                actions = {
                    if (canManageFamily) {
                        IconButton(
                            onClick = onOpenFamilyManagement,
                            modifier = Modifier.testTag("open_family_management_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Group,
                                contentDescription = "Manage Family Members",
                                tint = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                    IconButton(
                        onClick = onOpenProfile,
                        modifier = Modifier.testTag("open_profile_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AccountCircle,
                            contentDescription = "Edit Profile & Password",
                        )
                    }
                    IconButton(
                        onClick = { showBleDialog = true },
                        modifier = Modifier.testTag("open_ble_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Bluetooth,
                            contentDescription = "BLE Provision NodeMCU",
                            tint = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    if (isAdminUser) {
                        IconButton(
                            onClick = onOpenAdminConsole,
                            modifier = Modifier.testTag("open_admin_console_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AdminPanelSettings,
                                contentDescription = "Open Admin Console",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    IconButton(
                        onClick = { showCloudDialog = true },
                        modifier = Modifier.testTag("open_cloud_settings_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Cloud,
                            contentDescription = "Cloud Integrations & Account",
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showOnboardingSheet = true },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("add_device_fab"),
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("Add NodeMCU") },
            )
        },
    ) { innerPadding ->
        when (uiState) {
            HomeUiState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            }

            is HomeUiState.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(18.dp),
                    ) {
                        Text(
                            text = uiState.message,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(18.dp),
                        )
                    }
                }
            }

            is HomeUiState.Success -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    StatsBar(
                        onlineDevices = uiState.onlineDevicesCount,
                        totalDevices = uiState.devices.size,
                        activeRelays = uiState.activeRelaysCount,
                        useLocalIpPreferred = uiState.useLocalIpPreferred,
                        onToggleNetworkMode = { onToggleLocalIp(!uiState.useLocalIpPreferred) },
                    )

                    RoomFilter(
                        rooms = uiState.rooms,
                        selectedRoomId = uiState.selectedRoomId,
                        onSelectRoom = onSelectRoom,
                        onAddRoomClick = { showNewRoomDialog = true },
                    )

                    val filteredDevices = uiState.filteredDevices
                    if (filteredDevices.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(
                                        1.dp,
                                        MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                                        RoundedCornerShape(24.dp)
                                    ),
                            ) {
                                Column(
                                    modifier = Modifier.padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(56.dp)
                                            .background(
                                                MaterialTheme.colorScheme.secondaryContainer,
                                                RoundedCornerShape(16.dp)
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.DeveloperBoard,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.size(30.dp),
                                        )
                                    }
                                    Text(
                                        text = "No NodeMCUs in This View",
                                        style = MaterialTheme.typography.titleLarge,
                                    )
                                    Text(
                                        text = "Pair a new NodeMCU over BLE to configure Wi-Fi, or manually register one with its MAC & GPIO pins (D1, D2, A0).",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        OutlinedButton(
                                            onClick = { showBleDialog = true },
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Icon(Icons.Filled.Bluetooth, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("BLE Pair")
                                        }
                                        Button(
                                            onClick = { showOnboardingSheet = true },
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Text("Add Node")
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 310.dp),
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = 4.dp,
                                bottom = 96.dp,
                            ),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(filteredDevices, key = { it.deviceId }) { device ->
                                val roomName = uiState.rooms
                                    .firstOrNull { it.roomId == device.roomId }
                                    ?.name ?: "Unassigned"
                                val deviceEndpoints = uiState.endpoints
                                    .filter { it.deviceId == device.deviceId }

                                val activity = uiState.deviceActivity[device.deviceId]
                                val isOnline = activity?.isOnline ?: false
                                val activitySubtext = activity?.relativeLastSeen ?: "Never connected"
                                val defaultMode = if (isOnline) {
                                    DeviceConnectionMode.CLOUD
                                } else {
                                    DeviceConnectionMode.OFFLINE
                                }
                                val probedMode = controlUiState.connectionModes[device.deviceId]
                                val mode = when {
                                    isOnline -> DeviceConnectionMode.CLOUD
                                    probedMode == DeviceConnectionMode.LOCAL -> DeviceConnectionMode.LOCAL
                                    else -> defaultMode
                                }
                                val resolvedIp = device.localIp.takeIf { it.isNotBlank() }
                                    ?: controlUiState.resolvedLocalIps[device.deviceId]

                                DeviceCard(
                                    device = device,
                                    roomName = roomName,
                                    endpoints = deviceEndpoints,
                                    isOnline = isOnline,
                                    activitySubtext = activitySubtext,
                                    connectionMode = mode,
                                    resolvedLocalIp = resolvedIp,
                                    localRelayOverrides = controlUiState.localRelayOverrides,
                                    localAnalogOverrides = controlUiState.localAnalogOverrides,
                                    pendingEndpointIds = controlUiState.pendingEndpointIds,
                                    onToggleRelay = { ep -> onToggleRelay(device, ep) },
                                    onReadAnalogA0 = { ep -> onReadAnalogA0(device, ep) },
                                    onEditDevice = {
                                        editingDevice = device
                                        showDeviceManageSheet = true
                                    },
                                    onOpenCodeViewer = { onOpenCodeViewer(device.deviceId) },
                                    onConfigurePins = { onOpenPinConfig(device.deviceId) },
                                )
                            }
                        }
                    }
                }

                if (showOnboardingSheet) {
                    AddDeviceBottomSheet(
                        viewModel = onboardingViewModel,
                        rooms = uiState.rooms,
                        currentUserId = currentUserId,
                        activeHomeId = uiState.activeHomeId,
                        defaultRoomId = uiState.selectedRoomId,
                        onDismiss = { showOnboardingSheet = false },
                        onNavigateToPinConfig = onOpenPinConfig,
                    )
                }

                if (showDeviceManageSheet) {
                    val existingEndpoints = editingDevice?.let { dev ->
                        uiState.endpoints.filter { it.deviceId == dev.deviceId }
                    }.orEmpty()
                    DeviceManageDialog(
                        editingDevice = editingDevice,
                        existingEndpoints = existingEndpoints,
                        rooms = uiState.rooms,
                        defaultRoomId = uiState.selectedRoomId,
                        onDismiss = { showDeviceManageSheet = false },
                        onSave = { name, mac, ip, roomId, status, drafts ->
                            onSaveDevice(editingDevice, name, mac, ip, roomId, status, drafts)
                            showDeviceManageSheet = false
                        },
                        onDeleteDevice = { dev ->
                            onDeleteDevice(dev, uiState.endpoints)
                            showDeviceManageSheet = false
                        },
                        onDeleteExistingEndpoint = onDeleteEndpoint,
                        onOpenPinConfig = { devId ->
                            showDeviceManageSheet = false
                            onOpenPinConfig(devId)
                        },
                        onOpenCodeViewer = { devId ->
                            showDeviceManageSheet = false
                            onOpenCodeViewer(devId)
                        },
                    )
                }

                if (showBleDialog) {
                    BluetoothDialog(
                        bleManager = bleManager,
                        rooms = uiState.rooms,
                        currentUserId = currentUserId,
                        onDismiss = { showBleDialog = false },
                        onNodeProvisioned = { name, mac, ip, roomId ->
                            onProvisionBleNode(name, mac, ip, roomId)
                        },
                    )
                }

                if (showCloudDialog) {
                    CloudSettingsDialog(
                        googleHomeLinked = uiState.googleHomeLinked,
                        alexaLinked = uiState.alexaLinked,
                        useLocalIpPreferred = uiState.useLocalIpPreferred,
                        isBusy = isBusy,
                        onToggleLocalIpPreferred = onToggleLocalIp,
                        onLinkGoogleHome = onLinkGoogleHome,
                        onLinkAlexa = onLinkAlexa,
                        onRequestAdminSupport = onRequestAdminSupport,
                        onSignOut = {
                            showCloudDialog = false
                            onSignOut()
                        },
                        onDismiss = { showCloudDialog = false },
                    )
                }

                if (showNewRoomDialog) {
                    NewRoomDialog(
                        onDismiss = { showNewRoomDialog = false },
                        onCreateRoom = { name, icon ->
                            onCreateRoom(name, icon)
                            showNewRoomDialog = false
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewRoomDialog(
    onDismiss: () -> Unit,
    onCreateRoom: (name: String, icon: String) -> Unit,
) {
    var roomName by remember { mutableStateOf("") }
    var selectedIcon by remember { mutableStateOf("weekend") }
    val iconChoices = listOf(
        "weekend" to "Living",
        "bed" to "Bedroom",
        "kitchen" to "Kitchen",
        "computer" to "Office",
        "board" to "Lab",
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create Smart Room") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = roomName,
                    onValueChange = { roomName = it },
                    label = { Text("Room Name") },
                    placeholder = { Text("Living Room") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_room_name_input"),
                )
                Text("Room Icon", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    iconChoices.forEach { (key, label) ->
                        FilterChip(
                            selected = selectedIcon == key,
                            onClick = { selectedIcon = key },
                            label = { Text(label) },
                            leadingIcon = {
                                Icon(
                                    imageVector = roomIconForName(key),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { if (roomName.isNotBlank()) onCreateRoom(roomName, selectedIcon) },
                modifier = Modifier.testTag("confirm_new_room_button"),
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
