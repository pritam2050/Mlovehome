package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.Device
import com.example.data.model.Endpoint
import com.example.firmware.BoardType
import com.example.firmware.FirmwareGenerator
import com.example.firmware.PinOption
import java.util.Locale

data class AppliancePinMapping(
    val existingEndpointId: String? = null,
    val applianceName: String,
    val type: String,
    val pinCode: String,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DeviceConfigurationScreen(
    device: Device,
    existingEndpoints: List<Endpoint>,
    isBusy: Boolean,
    onSaveMappings: (List<AppliancePinMapping>, deletedEndpointIds: List<String>) -> Unit,
    onGenerateFirmwareClick: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    val board = BoardType.fromString(device.boardType)
    val digitalPins = remember(board) {
        FirmwareGenerator.pinsForBoard(board, analogOnly = false).filter { !it.isAdc }
    }
    val analogPins = remember(board) {
        FirmwareGenerator.pinsForBoard(board, analogOnly = true)
    }

    val mappings = remember(device.deviceId, existingEndpoints, board) {
        mutableStateListOf<AppliancePinMapping>().apply {
            if (existingEndpoints.isNotEmpty()) {
                val claimed = mutableSetOf<String>()
                existingEndpoints.forEach { ep ->
                    val resolvedPin = if (ep.type == Endpoint.TYPE_ANALOG_SENSOR) {
                        analogPins.firstOrNull { it.pinCode.equals(ep.pin, ignoreCase = true) }?.pinCode
                            ?: analogPins.firstOrNull()?.pinCode
                            ?: "A0"
                    } else if (board == BoardType.ESP32) {
                        FirmwareGenerator.normalizeEsp32RelayPin(ep.pin)
                            ?: digitalPins.firstOrNull { it.pinCode !in claimed }?.pinCode
                            ?: digitalPins.first().pinCode
                    } else {
                        digitalPins.firstOrNull { it.pinCode.equals(ep.pin, ignoreCase = true) }?.pinCode
                            ?: ep.pin.trim().uppercase(Locale.US)
                    }
                    claimed.add(resolvedPin.uppercase(Locale.US))
                    add(
                        AppliancePinMapping(
                            existingEndpointId = ep.endpointId,
                            applianceName = ep.name,
                            type = ep.type,
                            pinCode = resolvedPin,
                        )
                    )
                }
            } else {
                add(
                    AppliancePinMapping(
                        applianceName = "Ceiling Fan",
                        type = Endpoint.TYPE_RELAY,
                        pinCode = digitalPins.firstOrNull()?.pinCode ?: if (board == BoardType.ESP32) "R1" else "D1",
                    )
                )
                add(
                    AppliancePinMapping(
                        applianceName = "Main Light",
                        type = Endpoint.TYPE_RELAY,
                        pinCode = digitalPins.getOrNull(1)?.pinCode ?: if (board == BoardType.ESP32) "R2" else "D2",
                    )
                )
                add(
                    AppliancePinMapping(
                        applianceName = "Relay Voltage Check",
                        type = Endpoint.TYPE_ANALOG_SENSOR,
                        pinCode = analogPins.firstOrNull()?.pinCode ?: "A0",
                    )
                )
            }
        }
    }
    val deletedIds = remember(device.deviceId) { mutableStateListOf<String>() }

    val usedDigitalPins = mappings
        .filter { it.type == Endpoint.TYPE_RELAY }
        .map { it.pinCode.uppercase(Locale.US) }
        .toSet()
    val nextFreeDigitalPin = digitalPins.firstOrNull { it.pinCode.uppercase(Locale.US) !in usedDigitalPins }?.pinCode

    val duplicatePins = mappings
        .groupingBy { it.pinCode.trim().uppercase(Locale.US) }
        .eachCount()
        .filterValues { it > 1 }
        .keys

    val quickAppliances = listOf("Fan", "Light", "TV", "AC", "Water Pump")

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("config_back_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = {
                    Column {
                        Text("Appliance & Pin Mapping", style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = "${device.name} • ${board.displayName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = onGenerateFirmwareClick,
                        modifier = Modifier.testTag("open_firmware_from_config"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Code,
                            contentDescription = "View Generated Firmware",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 4.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            val pin = nextFreeDigitalPin ?: return@OutlinedButton
                            mappings.add(
                                AppliancePinMapping(
                                    applianceName = "Appliance ${mappings.size + 1}",
                                    type = Endpoint.TYPE_RELAY,
                                    pinCode = pin,
                                )
                            )
                        },
                        enabled = nextFreeDigitalPin != null,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("add_appliance_row_button"),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (nextFreeDigitalPin != null) "Add Pin" else "All Used")
                    }
                    Button(
                        onClick = { onSaveMappings(mappings.toList(), deletedIds.toList()) },
                        enabled = !isBusy && mappings.isNotEmpty() && duplicatePins.isEmpty(),
                        modifier = Modifier
                            .weight(1.3f)
                            .height(48.dp)
                            .testTag("save_pin_mappings_button"),
                    ) {
                        Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (isBusy) "Syncing..." else "Save & Generate Code")
                    }
                }
            }
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (duplicatePins.isNotEmpty()) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.error.copy(alpha = 0.5f),
                                RoundedCornerShape(14.dp),
                            )
                            .testTag("duplicate_pin_warning_banner"),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Warning,
                                contentDescription = "Duplicate pin conflict",
                                tint = MaterialTheme.colorScheme.error,
                            )
                            Text(
                                text = "Duplicate pin assignment detected (${duplicatePins.joinToString(", ")}). Assign a unique pin to each appliance before saving.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            item {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(16.dp),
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
                            Icon(Icons.Filled.DeveloperBoard, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                            Text(
                                text = "Quick Add Appliance (${board.id} • ${digitalPins.size - usedDigitalPins.size}/${digitalPins.size} relay slots free)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            quickAppliances.forEach { preset ->
                                AssistChip(
                                    onClick = {
                                        val pin = nextFreeDigitalPin ?: return@AssistChip
                                        mappings.add(
                                            AppliancePinMapping(
                                                applianceName = preset,
                                                type = Endpoint.TYPE_RELAY,
                                                pinCode = pin,
                                            )
                                        )
                                    },
                                    enabled = nextFreeDigitalPin != null,
                                    label = { Text("+ $preset") },
                                )
                            }
                        }
                    }
                }
            }

            itemsIndexed(mappings) { index, item ->
                val availablePins = if (item.type == Endpoint.TYPE_ANALOG_SENSOR) analogPins else digitalPins
                val usedPinsByOthers = mappings
                    .mapIndexedNotNull { idx, other ->
                        if (idx == index) null else other.pinCode.trim().uppercase(Locale.US)
                    }
                    .toSet()
                val firstFreeDigital = digitalPins.firstOrNull { it.pinCode.uppercase(Locale.US) !in usedPinsByOthers }?.pinCode
                val firstFreeAnalog = analogPins.firstOrNull { it.pinCode.uppercase(Locale.US) !in usedPinsByOthers }?.pinCode
                val isPinConflicting = item.pinCode.trim().uppercase(Locale.US) in duplicatePins

                AppliancePinCard(
                    index = index,
                    mapping = item,
                    availablePins = availablePins,
                    usedPinsByOthers = usedPinsByOthers,
                    isPinConflicting = isPinConflicting,
                    nextFreeDigitalPin = firstFreeDigital,
                    nextFreeAnalogPin = firstFreeAnalog,
                    onUpdate = { updated -> mappings[index] = updated },
                    onRemove = {
                        item.existingEndpointId?.let { deletedIds.add(it) }
                        mappings.removeAt(index)
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppliancePinCard(
    index: Int,
    mapping: AppliancePinMapping,
    availablePins: List<PinOption>,
    usedPinsByOthers: Set<String>,
    isPinConflicting: Boolean,
    nextFreeDigitalPin: String?,
    nextFreeAnalogPin: String?,
    onUpdate: (AppliancePinMapping) -> Unit,
    onRemove: () -> Unit,
) {
    var pinDropdownExpanded by remember { mutableStateOf(false) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = if (isPinConflicting) 1.5.dp else 1.dp,
                color = if (isPinConflicting) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                },
                shape = RoundedCornerShape(18.dp),
            ),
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
                Text(
                    text = "Channel #${index + 1}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier.testTag("remove_mapping_$index"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = "Remove appliance mapping",
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }

            OutlinedTextField(
                value = mapping.applianceName,
                onValueChange = { onUpdate(mapping.copy(applianceName = it)) },
                label = { Text("Appliance Name") },
                placeholder = { Text("e.g., Fan, Light, TV") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("appliance_name_input_$index"),
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = mapping.type == Endpoint.TYPE_RELAY,
                    enabled = mapping.type == Endpoint.TYPE_RELAY || nextFreeDigitalPin != null,
                    onClick = {
                        if (mapping.type != Endpoint.TYPE_RELAY && nextFreeDigitalPin != null) {
                            onUpdate(
                                mapping.copy(
                                    type = Endpoint.TYPE_RELAY,
                                    pinCode = nextFreeDigitalPin,
                                )
                            )
                        }
                    },
                    label = { Text("5V Relay") },
                )
                FilterChip(
                    selected = mapping.type == Endpoint.TYPE_ANALOG_SENSOR,
                    enabled = mapping.type == Endpoint.TYPE_ANALOG_SENSOR || nextFreeAnalogPin != null,
                    onClick = {
                        if (mapping.type != Endpoint.TYPE_ANALOG_SENSOR && nextFreeAnalogPin != null) {
                            onUpdate(
                                mapping.copy(
                                    type = Endpoint.TYPE_ANALOG_SENSOR,
                                    pinCode = nextFreeAnalogPin,
                                )
                            )
                        }
                    },
                    label = { Text("Analog Check (A0)") },
                )
            }

            // Dynamic Board-Filtered Pin Dropdown (blocks duplicate pins)
            ExposedDropdownMenuBox(
                expanded = pinDropdownExpanded,
                onExpandedChange = { pinDropdownExpanded = !pinDropdownExpanded },
            ) {
                val selectedLabel = availablePins.firstOrNull {
                    it.pinCode.equals(mapping.pinCode, ignoreCase = true)
                }?.label ?: mapping.pinCode
                OutlinedTextField(
                    value = selectedLabel,
                    onValueChange = {},
                    readOnly = true,
                    isError = isPinConflicting,
                    supportingText = if (isPinConflicting) {
                        { Text("Pin already assigned to another appliance") }
                    } else null,
                    label = { Text("Assigned I/O Pin") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = pinDropdownExpanded) },
                    modifier = Modifier
                        .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                        .fillMaxWidth()
                        .testTag("pin_dropdown_$index"),
                )

                ExposedDropdownMenu(
                    expanded = pinDropdownExpanded,
                    onDismissRequest = { pinDropdownExpanded = false },
                ) {
                    availablePins.forEach { option ->
                        val isUsedByOther = option.pinCode.uppercase(Locale.US) in usedPinsByOthers
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = if (isUsedByOther) "${option.label} (In Use)" else option.label,
                                    color = if (isUsedByOther) {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                )
                            },
                            enabled = !isUsedByOther,
                            onClick = {
                                if (!isUsedByOther) {
                                    onUpdate(mapping.copy(pinCode = option.pinCode))
                                    pinDropdownExpanded = false
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}
