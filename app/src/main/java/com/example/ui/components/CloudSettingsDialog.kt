package com.example.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material.icons.filled.VoiceChat
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.ui.theme.MintOnline

@Composable
fun CloudSettingsDialog(
    googleHomeLinked: Boolean,
    alexaLinked: Boolean,
    useLocalIpPreferred: Boolean,
    isBusy: Boolean,
    onToggleLocalIpPreferred: (Boolean) -> Unit,
    onLinkGoogleHome: (String) -> Unit,
    onLinkAlexa: (String) -> Unit,
    onRequestAdminSupport: (String) -> Unit,
    onSignOut: () -> Unit,
    onDismiss: () -> Unit,
) {
    var googleAuthCode by remember { mutableStateOf("") }
    var alexaAuthCode by remember { mutableStateOf("") }
    var supportNote by remember { mutableStateOf("") }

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
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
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
                            imageVector = Icons.Filled.CloudSync,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Column {
                            Text("Cloud & Voice Integrations", style = MaterialTheme.typography.titleLarge)
                            Text(
                                text = "Firebase Cloud Functions & LAN Routing",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "Close Cloud Settings")
                    }
                }

                // Local IP vs Cloud toggle
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Direct NodeMCU LAN IP Calls", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Send instant HTTP relay/A0 calls on local Wi-Fi alongside Firestore sync.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = useLocalIpPreferred,
                            onCheckedChange = onToggleLocalIpPreferred,
                        )
                    }
                }

                // GoogleHomeLink placeholder + Cloud Function trigger
                GoogleHomeLinkCard(
                    linked = googleHomeLinked,
                    authCode = googleAuthCode,
                    onAuthCodeChange = { googleAuthCode = it },
                    isBusy = isBusy,
                    onLinkClick = { onLinkGoogleHome(googleAuthCode) },
                )

                // AlexaLink placeholder + Cloud Function trigger
                AlexaLinkCard(
                    linked = alexaLinked,
                    authCode = alexaAuthCode,
                    onAuthCodeChange = { alexaAuthCode = it },
                    isBusy = isBusy,
                    onLinkClick = { onLinkAlexa(alexaAuthCode) },
                )

                HorizontalDivider()

                // Request Admin Assistance
                Text("Node Claim / Admin Support", style = MaterialTheme.typography.titleMedium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = supportNote,
                        onValueChange = { supportNote = it },
                        label = { Text("Request note for Admin") },
                        placeholder = { Text("Assign NodeMCU MAC AA:BB...") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = {
                            onRequestAdminSupport(supportNote)
                            supportNote = ""
                        },
                        modifier = Modifier.height(52.dp),
                    ) {
                        Icon(Icons.Filled.SupportAgent, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                }

                OutlinedButton(
                    onClick = onSignOut,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("sign_out_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Logout,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Sign Out")
                }
            }
        }
    }
}

@Composable
fun GoogleHomeLinkCard(
    linked: Boolean,
    authCode: String,
    onAuthCodeChange: (String) -> Unit,
    isBusy: Boolean,
    onLinkClick: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.25f),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            .testTag("google_home_link_card"),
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Filled.Home, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                    Column {
                        Text("Google Home Smart Action", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Endpoint: google-smart-home",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (linked) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = "Linked", tint = MintOnline)
                }
            }

            OutlinedTextField(
                value = authCode,
                onValueChange = onAuthCodeChange,
                label = { Text("Google OAuth Link Code (Optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Button(
                onClick = onLinkClick,
                enabled = !isBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("link_google_home_button"),
            ) {
                Text(if (linked) "Re-Sync Google Home" else "Link Google Home")
            }
        }
    }
}

@Composable
fun AlexaLinkCard(
    linked: Boolean,
    authCode: String,
    onAuthCodeChange: (String) -> Unit,
    isBusy: Boolean,
    onLinkClick: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            .testTag("alexa_link_card"),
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Filled.VoiceChat, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column {
                        Text("Amazon Alexa Smart Home Skill", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Endpoint: alexa-smart-home",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (linked) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = "Linked", tint = MintOnline)
                }
            }

            OutlinedTextField(
                value = authCode,
                onValueChange = onAuthCodeChange,
                label = { Text("Amazon Skill Auth Code (Optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedButton(
                onClick = onLinkClick,
                enabled = !isBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("link_alexa_button"),
            ) {
                Text(if (linked) "Re-Sync Amazon Alexa" else "Link Amazon Alexa")
            }
        }
    }
}
