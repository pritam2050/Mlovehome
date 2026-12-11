package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.firebase.DeviceActivityMonitor
import com.example.data.model.Device
import com.example.data.model.Endpoint
import com.example.data.remote.DeviceConnectionMode
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.MintOnline
import com.example.ui.theme.RoseOffline
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeviceCard(
    device: Device,
    roomName: String,
    endpoints: List<Endpoint>,
    isOnline: Boolean = false,
    activitySubtext: String = DeviceActivityMonitor.formatRelativeLastSeen(device.lastSeen, isOnline),
    connectionMode: DeviceConnectionMode = if (isOnline) DeviceConnectionMode.CLOUD else DeviceConnectionMode.OFFLINE,
    resolvedLocalIp: String? = device.localIp.takeIf { it.isNotBlank() },
    localRelayOverrides: Map<String, Boolean> = emptyMap(),
    localAnalogOverrides: Map<String, Long> = emptyMap(),
    pendingEndpointIds: Set<String> = emptySet(),
    onToggleRelay: (Endpoint) -> Unit,
    onReadAnalogA0: (Endpoint) -> Unit,
    onEditDevice: () -> Unit,
    onOpenCodeViewer: () -> Unit,
    onConfigurePins: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isLocalMode = connectionMode == DeviceConnectionMode.LOCAL
    val isCloudMode = isOnline && connectionMode == DeviceConnectionMode.CLOUD
    val canControlLocally = !resolvedLocalIp.isNullOrBlank()
    val isDimmedOffline = !isOnline && !isLocalMode
    val hasActiveRelay = endpoints.any { ep ->
        ep.isRelay && (localRelayOverrides[ep.endpointId] ?: ep.relayState)
    }

    val borderColor by animateColorAsState(
        targetValue = when {
            isLocalMode -> AmberWarn.copy(alpha = 0.78f)
            hasActiveRelay && isCloudMode -> MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)
            isOnline -> MintOnline.copy(alpha = 0.45f)
            else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
        },
        animationSpec = spring(),
        label = "deviceCardBorder",
    )

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(22.dp),
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, borderColor, RoundedCornerShape(22.dp))
            .clip(RoundedCornerShape(22.dp))
            .clickable(onClick = onOpenCodeViewer)
            .testTag("device_card_${device.deviceId}"),
    ) {
        Column(
            modifier = Modifier
                .background(
                    when {
                        isLocalMode -> Brush.verticalGradient(
                            colors = listOf(AmberWarn.copy(alpha = 0.09f), Color.Transparent)
                        )
                        hasActiveRelay && isOnline -> Brush.verticalGradient(
                            colors = listOf(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f), Color.Transparent)
                        )
                        else -> Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
                    }
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Card Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                when {
                                    isLocalMode -> AmberWarn.copy(alpha = 0.16f)
                                    isOnline -> MaterialTheme.colorScheme.secondaryContainer
                                    else -> MaterialTheme.colorScheme.surfaceVariant
                                }
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = when {
                                isLocalMode -> Icons.Filled.Lan
                                isOnline -> Icons.Filled.Wifi
                                else -> Icons.Filled.WifiOff
                            },
                            contentDescription = if (isOnline) "Online" else if (isLocalMode) "Local Mode" else "Offline",
                            tint = when {
                                isLocalMode -> AmberWarn
                                isOnline -> MintOnline
                                else -> RoseOffline
                            },
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = device.name,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = roomName,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "•",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = device.macAddress,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                                maxLines = 1,
                            )
                        }
                        // Status Pill (Online/Offline dot), Optional Local Fallback Badge & Board Type
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            PresenceStatusPill(
                                isOnline = isOnline,
                                deviceId = device.deviceId,
                            )
                            if (isLocalMode) {
                                ConnectionModeBadge(
                                    mode = DeviceConnectionMode.LOCAL,
                                    deviceId = device.deviceId,
                                )
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                                shape = RoundedCornerShape(6.dp),
                            ) {
                                Text(
                                    text = device.boardType,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                        // Relative Activity Subtext + RSSI / LAN IP telemetry
                        Text(
                            text = buildString {
                                append(activitySubtext)
                                if (device.rssi < 0) append(" • ${device.rssi} dBm")
                                if (!resolvedLocalIp.isNullOrBlank()) append(" • $resolvedLocalIp")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isOnline) MintOnline.copy(alpha = 0.88f) else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("device_activity_subtext_${device.deviceId}"),
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onOpenCodeViewer,
                        modifier = Modifier.testTag("code_viewer_device_${device.deviceId}"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Code,
                            contentDescription = "Generate firmware for ${device.name}",
                            tint = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    IconButton(
                        onClick = onEditDevice,
                        modifier = Modifier.testTag("edit_device_${device.deviceId}"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Edit,
                            contentDescription = "Manage ${device.name}",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (endpoints.isEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onConfigurePins)
                        .testTag("configure_pins_empty_${device.deviceId}"),
                ) {
                    Text(
                        text = "No relays or A0 sensors mapped yet. Tap here to assign GPIO pins.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            } else {
                endpoints.forEach { endpoint ->
                    if (endpoint.isRelay) {
                        val effectiveState = localRelayOverrides[endpoint.endpointId] ?: endpoint.relayState
                        val isPending = endpoint.endpointId in pendingEndpointIds
                        DeviceSwitch(
                            endpoint = endpoint.copy(relayState = effectiveState),
                            enabled = (isOnline || isLocalMode || canControlLocally) && !isPending,
                            isDimmedOffline = isDimmedOffline,
                            isLocalMode = isLocalMode,
                            isPending = isPending,
                            onToggle = { onToggleRelay(endpoint) },
                        )
                    } else {
                        val effectiveAnalog = localAnalogOverrides[endpoint.endpointId] ?: endpoint.analogValue
                        AnalogSensorTelemetryRow(
                            endpoint = endpoint.copy(analogValue = effectiveAnalog),
                            isEsp32 = device.isEsp32,
                            onRefresh = { onReadAnalogA0(endpoint) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PresenceStatusPill(
    isOnline: Boolean,
    deviceId: String,
    modifier: Modifier = Modifier,
) {
    val dotColor = if (isOnline) MintOnline else RoseOffline
    val bgColor = if (isOnline) MintOnline.copy(alpha = 0.16f) else RoseOffline.copy(alpha = 0.14f)
    val label = if (isOnline) "Online" else "Offline"

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(999.dp),
        modifier = modifier.testTag("presence_pill_$deviceId"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = dotColor,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun ConnectionModeBadge(
    mode: DeviceConnectionMode,
    deviceId: String,
    modifier: Modifier = Modifier,
) {
    val bgColor = when (mode) {
        DeviceConnectionMode.CLOUD -> MintOnline.copy(alpha = 0.16f)
        DeviceConnectionMode.LOCAL -> AmberWarn.copy(alpha = 0.18f)
        DeviceConnectionMode.OFFLINE -> RoseOffline.copy(alpha = 0.15f)
    }
    val fgColor = when (mode) {
        DeviceConnectionMode.CLOUD -> MintOnline
        DeviceConnectionMode.LOCAL -> AmberWarn
        DeviceConnectionMode.OFFLINE -> RoseOffline
    }
    val icon = when (mode) {
        DeviceConnectionMode.CLOUD -> Icons.Filled.CloudDone
        DeviceConnectionMode.LOCAL -> Icons.Filled.Lan
        DeviceConnectionMode.OFFLINE -> Icons.Filled.CloudOff
    }

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(6.dp),
        modifier = modifier.testTag("connection_mode_badge_$deviceId"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = mode.label,
                tint = fgColor,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = mode.label,
                style = MaterialTheme.typography.labelSmall,
                color = fgColor,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun DeviceSwitch(
    endpoint: Endpoint,
    enabled: Boolean,
    isDimmedOffline: Boolean = false,
    isLocalMode: Boolean = false,
    isPending: Boolean = false,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor by animateColorAsState(
        targetValue = when {
            isDimmedOffline -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f)
            endpoint.relayState && isLocalMode -> AmberWarn.copy(alpha = 0.16f)
            endpoint.relayState -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
        },
        label = "relayBg",
    )

    Surface(
        color = containerColor,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (isDimmedOffline) 0.58f else 1f)
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onToggle)
            .testTag("device_switch_${endpoint.endpointId}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                isDimmedOffline -> MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                                endpoint.relayState && isLocalMode -> AmberWarn
                                endpoint.relayState -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                            }
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isPending) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = Color.White,
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.PowerSettingsNew,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Column {
                    Text(
                        text = endpoint.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = buildString {
                            append("5V RELAY • PIN ${endpoint.pin}")
                            if (isLocalMode) append(" • Local Wi-Fi")
                            else if (isDimmedOffline) append(" • Cloud Offline")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = when {
                            isLocalMode -> AmberWarn
                            isDimmedOffline -> RoseOffline.copy(alpha = 0.85f)
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }

            Switch(
                checked = endpoint.relayState,
                onCheckedChange = { onToggle() },
                enabled = enabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = if (isLocalMode) AmberWarn else MaterialTheme.colorScheme.primary,
                ),
            )
        }
    }
}

@Composable
fun AnalogSensorTelemetryRow(
    endpoint: Endpoint,
    isEsp32: Boolean = false,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pct = endpoint.normalizedPercentForBoard(isEsp32)
    val voltageStr = String.format(Locale.US, "%.2fV", pct * 3.3f)
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier.fillMaxWidth(),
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Sensors,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column {
                        Text(
                            text = endpoint.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "analogRead(${endpoint.pin}) • $voltageStr",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "${endpoint.analogValue} ${endpoint.unit ?: ""}".trim(),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.width(4.dp))
                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier.testTag("refresh_analog_${endpoint.endpointId}"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = "Poll analogRead(A0) sensor",
                            tint = MaterialTheme.colorScheme.secondary,
                        )
                    }
                }
            }

            LinearProgressIndicator(
                progress = { pct },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(999.dp)),
                color = MaterialTheme.colorScheme.secondary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )
        }
    }
}
