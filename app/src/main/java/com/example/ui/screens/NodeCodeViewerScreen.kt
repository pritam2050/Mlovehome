package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.firebase.FirebaseConfigProvider
import com.example.data.firebase.FirebaseConfigResult
import com.example.data.model.Device
import com.example.data.model.Endpoint
import com.example.firmware.BoardType
import com.example.firmware.FirmwareGenerator
import com.example.firmware.FirmwareLanguage
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NodeCodeViewerScreen(
    device: Device,
    endpoints: List<Endpoint>,
    onEditMappings: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var selectedLanguage by remember { mutableStateOf(FirmwareLanguage.ARDUINO_CPP) }
    var copiedRecently by remember { mutableStateOf(false) }
    var defaultWifiSsid by remember { mutableStateOf("") }
    var defaultWifiPass by remember { mutableStateOf("") }
    var wifiPasswordVisible by remember { mutableStateOf(false) }
    var wifiSectionExpanded by remember { mutableStateOf(true) }
    var relayActiveLow by remember { mutableStateOf(true) }

    val board = BoardType.fromString(device.boardType)
    val firebaseConfigResult = remember(context) {
        FirebaseConfigProvider.resolveConfig(context)
    }
    val activeConfig = (firebaseConfigResult as? FirebaseConfigResult.Available)?.config
    val configError = (firebaseConfigResult as? FirebaseConfigResult.Unavailable)?.reason

    val generatedCode = remember(
        device,
        endpoints,
        selectedLanguage,
        activeConfig,
        defaultWifiSsid,
        defaultWifiPass,
        relayActiveLow,
    ) {
        if (activeConfig != null) {
            FirmwareGenerator.generateFirmware(
                device = device,
                endpoints = endpoints,
                language = selectedLanguage,
                firebaseConfig = activeConfig,
                defaultWifiSsid = defaultWifiSsid,
                defaultWifiPass = defaultWifiPass,
                relayActiveLow = relayActiveLow,
            )
        } else {
            null
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("code_viewer_back_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = {
                    Column {
                        Text("Firmware Generator", style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = "${device.name} • ${board.displayName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = onEditMappings,
                        modifier = Modifier.testTag("edit_pin_mappings_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Edit,
                            contentDescription = "Edit Appliance Pin Mappings",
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
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = {
                            val codeToCopy = generatedCode ?: return@Button
                            val clipboard = context.getSystemService(ClipboardManager::class.java)
                            val clip = ClipData.newPlainText(
                                "${device.name}_${selectedLanguage.label}${selectedLanguage.extension}",
                                codeToCopy,
                            )
                            clipboard?.setPrimaryClip(clip)
                            copiedRecently = true
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    "Copied ${selectedLanguage.label} firmware for ${selectedLanguage.ideName}."
                                )
                            }
                        },
                        enabled = generatedCode != null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("copy_firmware_code_button"),
                    ) {
                        Icon(
                            imageVector = if (copiedRecently) Icons.Filled.Check else Icons.Filled.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            when {
                                generatedCode == null -> "Connect Firebase to Generate Firmware"
                                copiedRecently -> "Copied to Clipboard (${selectedLanguage.ideName})"
                                else -> "Copy Code for ${selectedLanguage.ideName}"
                            }
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Board, Active Firebase Project & Mapped Pins Summary
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), RoundedCornerShape(16.dp)),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Filled.Memory, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            text = "${board.id} • MAC ${device.macAddress}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    if (activeConfig != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CloudDone,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "Project: ${activeConfig.projectId} • Doc: devices/${device.deviceId}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (endpoints.isEmpty()) {
                            AssistChip(onClick = onEditMappings, label = { Text("Tap Edit to map appliances") })
                        } else {
                            endpoints.forEach { ep ->
                                AssistChip(
                                    onClick = onEditMappings,
                                    label = { Text("${ep.name} -> ${ep.pin}") },
                                )
                            }
                        }
                    }
                }
            }

            if (configError != null || generatedCode == null) {
                // Actionable Firebase Connection Error Banner (never emits broken firmware)
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.error, RoundedCornerShape(16.dp))
                        .testTag("firebase_config_error_banner"),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ErrorOutline,
                                contentDescription = "Firebase configuration error",
                                tint = MaterialTheme.colorScheme.error,
                            )
                            Text(
                                text = "Firebase Not Connected",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                        Text(
                            text = configError
                                ?: "Firebase configuration could not be read from app/google-services.json.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Text(
                            text = "How to fix: Open Android Studio, go to Tools -> Firebase, connect your project so app/google-services.json is generated with a valid apiKey and projectId, then rebuild the app.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            } else {
                // Optional Home Wi-Fi Pre-fill Card (eliminates fresh-flash AP trap)
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), RoundedCornerShape(16.dp)),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { wifiSectionExpanded = !wifiSectionExpanded }
                                .testTag("toggle_wifi_panel_button"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Wifi,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Column {
                                    Text(
                                        text = "Pre-fill 2.4 GHz Home Wi-Fi (Optional)",
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                    Text(
                                        text = if (defaultWifiSsid.isBlank()) {
                                            "Leave blank for HappyHome-Setup AP, or enter Wi-Fi to go online on first boot"
                                        } else {
                                            "Injected into sketch: DEFAULT_WIFI_SSID = \"$defaultWifiSsid\""
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Icon(
                                imageVector = if (wifiSectionExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = if (wifiSectionExpanded) "Collapse Wi-Fi settings" else "Expand Wi-Fi settings",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (wifiSectionExpanded) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedTextField(
                                    value = defaultWifiSsid,
                                    onValueChange = {
                                        defaultWifiSsid = it
                                        copiedRecently = false
                                    },
                                    label = { Text("Wi-Fi SSID") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("firmware_wifi_ssid_input"),
                                )
                                OutlinedTextField(
                                    value = defaultWifiPass,
                                    onValueChange = {
                                        defaultWifiPass = it
                                        copiedRecently = false
                                    },
                                    label = { Text("Password") },
                                    singleLine = true,
                                    visualTransformation = if (wifiPasswordVisible) {
                                        VisualTransformation.None
                                    } else {
                                        PasswordVisualTransformation()
                                    },
                                    trailingIcon = {
                                        IconButton(onClick = { wifiPasswordVisible = !wifiPasswordVisible }) {
                                            Icon(
                                                imageVector = if (wifiPasswordVisible) {
                                                    Icons.Filled.VisibilityOff
                                                } else {
                                                    Icons.Filled.Visibility
                                                },
                                                contentDescription = if (wifiPasswordVisible) "Hide password" else "Show password",
                                            )
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("firmware_wifi_pass_input"),
                                )
                            }
                        }
                    }
                }

                // Relay Polarity Switch (Active-LOW default for standard 4-channel 5V relay modules)
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), RoundedCornerShape(16.dp)),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Bolt,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Column {
                                Text(
                                    text = if (relayActiveLow) {
                                        "Relay Polarity: Active-LOW (5V Modules)"
                                    } else {
                                        "Relay Polarity: Active-HIGH"
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                )
                                Text(
                                    text = if (relayActiveLow) {
                                        "RELAY_ACTIVE_LOW = true (LOW = ON, HIGH = OFF)"
                                    } else {
                                        "RELAY_ACTIVE_LOW = false (HIGH = ON, LOW = OFF)"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Switch(
                            checked = relayActiveLow,
                            onCheckedChange = {
                                relayActiveLow = it
                                copiedRecently = false
                            },
                            modifier = Modifier.testTag("relay_polarity_switch"),
                        )
                    }
                }

                // Arduino C++ vs MicroPython Switcher
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    FirmwareLanguage.entries.forEachIndexed { idx, lang ->
                        SegmentedButton(
                            selected = selectedLanguage == lang,
                            onClick = {
                                selectedLanguage = lang
                                copiedRecently = false
                            },
                            shape = SegmentedButtonDefaults.itemShape(idx, FirmwareLanguage.entries.size),
                            modifier = Modifier.testTag("language_tab_${lang.name.lowercase()}"),
                        ) {
                            Text("${lang.label} (${lang.extension})")
                        }
                    }
                }

                // Code Display Container
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(bottom = 12.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xFF070B14))
                        .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), RoundedCornerShape(18.dp))
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(14.dp)
                        .testTag("generated_code_container"),
                ) {
                    Text(
                        text = generatedCode,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        ),
                        color = Color(0xFFE2E8F0),
                    )
                }
            }
        }
    }
}
