package com.example.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WifiLock
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ble.BleProvisioningManager
import com.example.ble.BleProvisioningState
import com.example.ble.ScannedBleNode
import com.example.data.firebase.FirebaseConfigProvider
import com.example.data.firebase.FirebaseConfigResult
import com.example.data.model.Device
import com.example.data.model.Room
import com.example.ui.theme.MintOnline

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BluetoothDialog(
    bleManager: BleProvisioningManager,
    rooms: List<Room>,
    currentUserId: String,
    onDismiss: () -> Unit,
    onNodeProvisioned: (name: String, macAddress: String, assignedIp: String?, roomId: String) -> Unit,
) {
    val context = LocalContext.current
    val scannedNodes by bleManager.scannedNodes.collectAsStateWithLifecycle()
    val bleState by bleManager.state.collectAsStateWithLifecycle()

    var hasPermission by remember { mutableStateOf(bleManager.hasBlePermissions()) }
    var filterMyLoveHomeOnly by remember { mutableStateOf(false) }
    var selectedNode by remember { mutableStateOf<ScannedBleNode?>(null) }
    var wifiSsid by remember { mutableStateOf("") }
    var wifiPassword by remember { mutableStateOf("") }
    var showWifiPassword by remember { mutableStateOf(false) }
    var selectedRoomId by remember {
        mutableStateOf(rooms.firstOrNull()?.roomId ?: Device.UNASSIGNED)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        hasPermission = results.values.all { it }
        if (hasPermission) {
            bleManager.startScan(filterMyLoveHomeOnly)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            bleManager.resetState()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), RoundedCornerShape(24.dp)),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.BluetoothSearching,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                        )
                        Column {
                            Text("BLE NodeMCU Provisioning", style = MaterialTheme.typography.titleLarge)
                            Text(
                                text = "Pair & transmit Wi-Fi credentials via BluetoothGatt",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("close_ble_dialog"),
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Close BLE provisioning")
                    }
                }

                // Permission / Scan Controls
                if (!hasPermission) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "Bluetooth scan and GATT connect permissions are required to discover unprovisioned NodeMCUs.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Button(
                                onClick = {
                                    permissionLauncher.launch(bleManager.requiredPermissions().toTypedArray())
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("grant_ble_permission_button"),
                            ) {
                                Text("Grant Bluetooth Permissions")
                            }
                        }
                    }
                } else {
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
                            Text("Filter UUID 0xFE50", style = MaterialTheme.typography.bodyMedium)
                        }
                        Button(
                            onClick = {
                                if (bleState is BleProvisioningState.Scanning) {
                                    bleManager.stopScan()
                                } else {
                                    selectedNode = null
                                    bleManager.startScan(filterMyLoveHomeOnly)
                                }
                            },
                            modifier = Modifier.testTag("ble_scan_button"),
                        ) {
                            Icon(Icons.Filled.Bluetooth, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (bleState is BleProvisioningState.Scanning) "Stop" else "Scan BLE")
                        }
                    }
                }

                // State Banner
                when (val state = bleState) {
                    is BleProvisioningState.Scanning -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("Scanning for unprovisioned NodeMCUs...", style = MaterialTheme.typography.bodyMedium)
                        }
                    }

                    is BleProvisioningState.Connecting -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("Opening GATT link to ${state.deviceName}...", style = MaterialTheme.typography.bodyMedium)
                        }
                    }

                    is BleProvisioningState.Connected -> {
                        Text(
                            text = "Connected to ${state.macAddress}. Discovering 0xFE50 GATT service...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }

                    is BleProvisioningState.SendingCredentials -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(state.stepLabel, style = MaterialTheme.typography.bodyMedium)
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
                                    Text(
                                        text = "${state.deviceName} provisioned!",
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                }
                                Text(
                                    text = "MAC: ${state.macAddress} ${state.assignedIp?.let { "• IP: $it" } ?: ""}",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                Button(
                                    onClick = {
                                        onNodeProvisioned(
                                            state.deviceName,
                                            state.macAddress,
                                            state.assignedIp,
                                            selectedRoomId,
                                        )
                                        onDismiss()
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("Save NodeMCU to MyLoveHome")
                                }
                            }
                        }
                    }

                    is BleProvisioningState.Error -> {
                        Surface(
                            color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = state.message,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }

                    BleProvisioningState.Idle -> Unit
                }

                // Scanned Node List OR Credential Provisioning Form
                val activeNode = selectedNode
                if (activeNode == null) {
                    if (scannedNodes.isEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "Tap Scan BLE near an unprovisioned NodeMCU broadcasting provisioning service 0xFE50.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(14.dp),
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(220.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(scannedNodes, key = { it.macAddress }) { node ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable { selectedNode = node },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(node.name, style = MaterialTheme.typography.titleMedium)
                                            Text(
                                                text = node.macAddress,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.secondary,
                                            )
                                        }
                                        Text(
                                            text = "${node.rssi} dBm",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column {
                                    Text("Pairing: ${activeNode.name}", style = MaterialTheme.typography.titleMedium)
                                    Text(activeNode.macAddress, style = MaterialTheme.typography.labelSmall)
                                }
                                OutlinedButton(onClick = { selectedNode = null }) {
                                    Text("Change")
                                }
                            }

                            OutlinedTextField(
                                value = wifiSsid,
                                onValueChange = { wifiSsid = it },
                                label = { Text("2.4GHz Wi-Fi SSID") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("ble_wifi_ssid_input"),
                            )

                            OutlinedTextField(
                                value = wifiPassword,
                                onValueChange = { wifiPassword = it },
                                label = { Text("Wi-Fi Passkey") },
                                singleLine = true,
                                visualTransformation = if (showWifiPassword) {
                                    VisualTransformation.None
                                } else {
                                    PasswordVisualTransformation()
                                },
                                trailingIcon = {
                                    IconButton(onClick = { showWifiPassword = !showWifiPassword }) {
                                        Icon(
                                            imageVector = if (showWifiPassword) {
                                                Icons.Filled.VisibilityOff
                                            } else {
                                                Icons.Filled.Visibility
                                            },
                                            contentDescription = "Toggle Wi-Fi password visibility",
                                        )
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("ble_wifi_password_input"),
                            )

                            if (rooms.isNotEmpty()) {
                                Text("Target Room", style = MaterialTheme.typography.labelLarge)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    rooms.forEach { room ->
                                        FilterChip(
                                            selected = selectedRoomId == room.roomId,
                                            onClick = { selectedRoomId = room.roomId },
                                            label = { Text(room.name) },
                                        )
                                    }
                                }
                            }

                            Button(
                                onClick = {
                                    val activeConfig = (
                                        FirebaseConfigProvider.resolveConfig(context)
                                            as? FirebaseConfigResult.Available
                                        )?.config
                                    val derivedNodeId = "esp32_${activeNode.macAddress.replace(":", "").lowercase()}"
                                    bleManager.connectAndProvision(
                                        node = activeNode,
                                        wifiSsid = wifiSsid,
                                        wifiPassword = wifiPassword,
                                        ownerUid = currentUserId,
                                        firebaseApiKey = activeConfig?.apiKey.orEmpty(),
                                        firestoreServerUrl = activeConfig?.defaultFirestoreNodeUrl(derivedNodeId).orEmpty(),
                                    )
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("ble_send_credentials_button"),
                            ) {
                                Icon(Icons.Filled.WifiLock, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Pair & Send Wi-Fi Credentials")
                            }
                        }
                    }
                }
            }
        }
    }
}
