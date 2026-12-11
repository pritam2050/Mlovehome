package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.model.Device
import com.example.data.model.Endpoint
import com.example.data.model.Room
import com.example.firmware.BoardType
import com.example.firmware.FirmwareGenerator
import com.example.ui.viewmodel.EndpointDraft
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DeviceManageDialog(
    editingDevice: Device?,
    existingEndpoints: List<Endpoint>,
    rooms: List<Room>,
    defaultRoomId: String?,
    onDismiss: () -> Unit,
    onSave: (
        name: String,
        macAddress: String,
        localIp: String?,
        roomId: String,
        status: String,
        newEndpoints: List<EndpointDraft>,
    ) -> Unit,
    onDeleteDevice: (Device) -> Unit,
    onDeleteExistingEndpoint: (String) -> Unit,
    onOpenPinConfig: ((String) -> Unit)? = null,
    onOpenCodeViewer: ((String) -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var name by remember(editingDevice) { mutableStateOf(editingDevice?.name.orEmpty()) }
    var macAddress by remember(editingDevice) { mutableStateOf(editingDevice?.macAddress.orEmpty()) }
    var localIp by remember(editingDevice) { mutableStateOf(editingDevice?.localIp.orEmpty()) }
    var selectedRoomId by remember(editingDevice, defaultRoomId) {
        mutableStateOf(
            editingDevice?.roomId
                ?: defaultRoomId
                ?: rooms.firstOrNull()?.roomId
                ?: Device.UNASSIGNED
        )
    }
    var status by remember(editingDevice) {
        mutableStateOf(editingDevice?.status ?: Device.STATUS_ONLINE)
    }

    val board = BoardType.fromString(editingDevice?.boardType)
    val digitalPins = remember(board) {
        FirmwareGenerator.pinsForBoard(board, analogOnly = false).filter { !it.isAdc }
    }
    val analogPins = remember(board) {
        FirmwareGenerator.pinsForBoard(board, analogOnly = true)
    }

    val pendingEndpoints = remember(editingDevice, board) {
        mutableStateListOf<EndpointDraft>().apply {
            if (editingDevice == null) {
                add(EndpointDraft("Primary 5V Relay", Endpoint.TYPE_RELAY, digitalPins.firstOrNull()?.pinCode ?: "D1"))
                add(EndpointDraft("Ambient Sensor", Endpoint.TYPE_ANALOG_SENSOR, "A0", "raw"))
            }
        }
    }

    val usedPins = (existingEndpoints.map { it.pin.uppercase(Locale.US) } +
        pendingEndpoints.map { it.pin.uppercase(Locale.US) }).toSet()

    var newEpName by remember { mutableStateOf("") }
    var newEpType by remember { mutableStateOf(Endpoint.TYPE_RELAY) }
    var newEpPin by remember(board, existingEndpoints.size) {
        mutableStateOf(
            digitalPins.firstOrNull { it.pinCode.uppercase(Locale.US) !in usedPins }?.pinCode
                ?: digitalPins.firstOrNull()?.pinCode
                ?: "D1"
        )
    }
    var pinDropdownExpanded by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = if (editingDevice == null) "Add NodeMCU Controller" else "Manage ${editingDevice.name}",
                style = MaterialTheme.typography.headlineSmall,
            )

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Node Name") },
                placeholder = { Text("Living Room Relay Hub") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("device_name_input"),
            )

            OutlinedTextField(
                value = macAddress,
                onValueChange = { macAddress = it },
                label = { Text("${board.id} MAC Address") },
                placeholder = { Text("AA:BB:CC:DD:EE:01") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("device_mac_input"),
            )

            OutlinedTextField(
                value = localIp,
                onValueChange = { localIp = it },
                label = { Text("Local LAN IP (Optional)") },
                placeholder = { Text("192.168.1.45") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("device_ip_input"),
            )

            Text("Assign Room", style = MaterialTheme.typography.labelLarge)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (rooms.isEmpty()) {
                    FilterChip(
                        selected = selectedRoomId == Device.UNASSIGNED,
                        onClick = { selectedRoomId = Device.UNASSIGNED },
                        label = { Text("Unassigned (Create a room first to organize)") },
                    )
                } else {
                    rooms.forEach { room ->
                        FilterChip(
                            selected = selectedRoomId == room.roomId,
                            onClick = { selectedRoomId = room.roomId },
                            label = { Text(room.name) },
                        )
                    }
                }
            }

            Text("Node Status", style = MaterialTheme.typography.labelLarge)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                val statuses = listOf(Device.STATUS_ONLINE to "Online", Device.STATUS_OFFLINE to "Offline")
                statuses.forEachIndexed { idx, (value, label) ->
                    SegmentedButton(
                        selected = status == value,
                        onClick = { status = value },
                        shape = SegmentedButtonDefaults.itemShape(idx, statuses.size),
                    ) {
                        Text(label)
                    }
                }
            }

            HorizontalDivider()

            if (editingDevice != null && (onOpenPinConfig != null || onOpenCodeViewer != null)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (onOpenPinConfig != null) {
                        OutlinedButton(
                            onClick = { onOpenPinConfig(editingDevice.deviceId) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("manage_configure_pins_button"),
                        ) {
                            Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Map Pins")
                        }
                    }
                    if (onOpenCodeViewer != null) {
                        OutlinedButton(
                            onClick = { onOpenCodeViewer(editingDevice.deviceId) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("manage_view_firmware_button"),
                        ) {
                            Icon(Icons.Filled.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Firmware")
                        }
                    }
                }
            }

            Text("GPIO Relays & Analog A0 Endpoints", style = MaterialTheme.typography.titleMedium)

            existingEndpoints.forEach { ep ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(ep.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "${if (ep.isRelay) "5V Relay" else "Analog Sensor"} • Pin ${ep.pin}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { onDeleteExistingEndpoint(ep.endpointId) }) {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = "Delete ${ep.name}",
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            pendingEndpoints.forEachIndexed { index, draft ->
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${draft.name} (New)", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "${if (draft.type == Endpoint.TYPE_RELAY) "5V Relay" else "Analog Sensor"} • Pin ${draft.pin}",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        IconButton(onClick = { pendingEndpoints.removeAt(index) }) {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = "Remove pending endpoint",
                            )
                        }
                    }
                }
            }

            // Quick add endpoint row with board-filtered pin selector
            val availablePins = if (newEpType == Endpoint.TYPE_ANALOG_SENSOR) analogPins else digitalPins
            val pinAlreadyUsed = newEpPin.trim().uppercase(Locale.US) in usedPins
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = newEpName,
                    onValueChange = { newEpName = it },
                    label = { Text("Endpoint Name") },
                    placeholder = { Text("Desk Fan") },
                    singleLine = true,
                    modifier = Modifier.weight(1.25f),
                )
                ExposedDropdownMenuBox(
                    expanded = pinDropdownExpanded,
                    onExpandedChange = { pinDropdownExpanded = !pinDropdownExpanded },
                    modifier = Modifier.weight(0.95f),
                ) {
                    OutlinedTextField(
                        value = newEpPin,
                        onValueChange = {},
                        readOnly = true,
                        isError = pinAlreadyUsed,
                        label = { Text("Pin") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = pinDropdownExpanded) },
                        singleLine = true,
                        modifier = Modifier
                            .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                            .fillMaxWidth(),
                    )
                    ExposedDropdownMenu(
                        expanded = pinDropdownExpanded,
                        onDismissRequest = { pinDropdownExpanded = false },
                    ) {
                        availablePins.forEach { option ->
                            val taken = option.pinCode.uppercase(Locale.US) in usedPins
                            DropdownMenuItem(
                                text = { Text(if (taken) "${option.label} (In Use)" else option.label) },
                                enabled = !taken,
                                onClick = {
                                    if (!taken) {
                                        newEpPin = option.pinCode
                                        pinDropdownExpanded = false
                                    }
                                },
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = newEpType == Endpoint.TYPE_RELAY,
                    onClick = {
                        newEpType = Endpoint.TYPE_RELAY
                        newEpPin = digitalPins.firstOrNull { it.pinCode.uppercase(Locale.US) !in usedPins }?.pinCode
                            ?: digitalPins.firstOrNull()?.pinCode
                            ?: "D1"
                    },
                    label = { Text("5V Relay") },
                )
                FilterChip(
                    selected = newEpType == Endpoint.TYPE_ANALOG_SENSOR,
                    onClick = {
                        newEpType = Endpoint.TYPE_ANALOG_SENSOR
                        newEpPin = analogPins.firstOrNull()?.pinCode ?: "A0"
                    },
                    label = { Text("Analog A0") },
                )
                Spacer(Modifier.weight(1f))
                OutlinedButton(
                    onClick = {
                        val candidatePin = newEpPin.trim().uppercase(Locale.US)
                        if (newEpName.isNotBlank() && candidatePin.isNotBlank() && candidatePin !in usedPins) {
                            pendingEndpoints.add(
                                EndpointDraft(
                                    name = newEpName.trim(),
                                    type = newEpType,
                                    pin = candidatePin,
                                    unit = if (newEpType == Endpoint.TYPE_ANALOG_SENSOR) "raw" else "",
                                )
                            )
                            newEpName = ""
                            val updatedUsed = usedPins + candidatePin
                            if (newEpType == Endpoint.TYPE_RELAY) {
                                digitalPins.firstOrNull { it.pinCode.uppercase(Locale.US) !in updatedUsed }?.let {
                                    newEpPin = it.pinCode
                                }
                            }
                        }
                    },
                    enabled = newEpName.isNotBlank() && !pinAlreadyUsed,
                    modifier = Modifier.testTag("add_endpoint_draft_button"),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Bind Pin")
                }
            }

            Spacer(Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (editingDevice != null) {
                    OutlinedButton(
                        onClick = { onDeleteDevice(editingDevice) },
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("delete_device_button"),
                    ) {
                        Text("Remove Node")
                    }
                }
                Button(
                    onClick = {
                        onSave(
                            name,
                            macAddress,
                            localIp.ifBlank { null },
                            selectedRoomId,
                            status,
                            pendingEndpoints.toList(),
                        )
                    },
                    modifier = Modifier
                        .weight(1.4f)
                        .height(48.dp)
                        .testTag("save_device_button"),
                ) {
                    Text(if (editingDevice == null) "Register NodeMCU" else "Save Changes")
                }
            }
        }
    }
}
