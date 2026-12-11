package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.model.PhoneNumberUtils
import com.example.data.model.UserRole
import com.example.ui.viewmodel.ProfileUiState
import kotlinx.coroutines.flow.SharedFlow

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EditProfileScreen(
    uiState: ProfileUiState,
    events: SharedFlow<String>,
    onFirstNameChange: (String) -> Unit,
    onLastNameChange: (String) -> Unit,
    onPhoneChange: (String) -> Unit,
    onCountryCodeChange: (String) -> Unit,
    onSaveProfile: () -> Unit,
    onCurrentPasswordChange: (String) -> Unit,
    onNewPasswordChange: (String) -> Unit,
    onConfirmNewPasswordChange: (String) -> Unit,
    onChangePassword: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    val snackbarHostState = remember { SnackbarHostState() }
    var passwordSectionExpanded by remember { mutableStateOf(false) }
    var showCurrentPass by remember { mutableStateOf(false) }
    var showNewPass by remember { mutableStateOf(false) }
    var showConfirmPass by remember { mutableStateOf(false) }

    LaunchedEffect(events) {
        events.collect { msg -> snackbarHostState.showSnackbar(msg) }
    }

    val role = uiState.profile?.userRole ?: UserRole.OWNER
    val initials = buildString {
        uiState.firstName.trim().firstOrNull()?.let { append(it.uppercaseChar()) }
        uiState.lastName.trim().firstOrNull()?.let { append(it.uppercaseChar()) }
    }.ifBlank { uiState.email.firstOrNull()?.uppercaseChar()?.toString() ?: "U" }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("edit_profile_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
                title = {
                    Column {
                        Text("Edit Profile", style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = "Account Identity & Security",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        if (uiState.isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 600.dp)
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .navigationBarsPadding(),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // Identity Summary Card with Role Badge
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                                RoundedCornerShape(22.dp),
                            ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = initials,
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = uiState.profile?.fullName ?: "MyLoveHome User",
                                    style = MaterialTheme.typography.titleLarge,
                                )
                                Text(
                                    text = uiState.email.ifBlank { "No email on record" },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Surface(
                                    color = when (role) {
                                        UserRole.OWNER, UserRole.ADMIN -> MaterialTheme.colorScheme.primaryContainer
                                        UserRole.FAMILY_MEMBER -> MaterialTheme.colorScheme.secondaryContainer
                                    },
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier.testTag("profile_role_badge"),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Badge,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp),
                                            tint = when (role) {
                                                UserRole.OWNER, UserRole.ADMIN -> MaterialTheme.colorScheme.primary
                                                UserRole.FAMILY_MEMBER -> MaterialTheme.colorScheme.secondary
                                            },
                                        )
                                        Text(
                                            text = role.displayLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Editable Profile Details Card
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                                RoundedCornerShape(22.dp),
                            ),
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = "Personal Information",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )

                            AnimatedVisibility(visible = uiState.profileError != null) {
                                Surface(
                                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("profile_error_banner"),
                                ) {
                                    Text(
                                        text = uiState.profileError.orEmpty(),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.padding(12.dp),
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                OutlinedTextField(
                                    value = uiState.firstName,
                                    onValueChange = onFirstNameChange,
                                    label = { Text("First Name") },
                                    leadingIcon = { Icon(Icons.Filled.Person, contentDescription = null) },
                                    singleLine = true,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("profile_first_name_input"),
                                )
                                OutlinedTextField(
                                    value = uiState.lastName,
                                    onValueChange = onLastNameChange,
                                    label = { Text("Last Name") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("profile_last_name_input"),
                                )
                            }

                            OutlinedTextField(
                                value = uiState.email,
                                onValueChange = {},
                                readOnly = true,
                                enabled = false,
                                label = { Text("Email Address (Read-Only)") },
                                leadingIcon = { Icon(Icons.Filled.Email, contentDescription = null) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("profile_email_readonly"),
                            )

                            OutlinedTextField(
                                value = uiState.phoneNumber,
                                onValueChange = onPhoneChange,
                                label = { Text("Mobile Number") },
                                placeholder = { Text("9876543210 or +919876543210") },
                                leadingIcon = { Icon(Icons.Filled.PhoneAndroid, contentDescription = null) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("profile_phone_input"),
                            )

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                PhoneNumberUtils.supportedCountryCodes.forEach { (code, label) ->
                                    FilterChip(
                                        selected = uiState.countryCode == code,
                                        onClick = { onCountryCodeChange(code) },
                                        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                    )
                                }
                            }

                            if (uiState.phoneNumber.isNotBlank()) {
                                val normalized = PhoneNumberUtils.normalize(uiState.phoneNumber, uiState.countryCode)
                                Text(
                                    text = if (normalized != null) {
                                        "Saved in E.164 format for mobile login: $normalized"
                                    } else {
                                        "Enter 10 local digits or include country code (e.g. +919876543210)."
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (normalized != null) {
                                        MaterialTheme.colorScheme.secondary
                                    } else {
                                        MaterialTheme.colorScheme.error
                                    },
                                )
                            }

                            Button(
                                onClick = onSaveProfile,
                                enabled = !uiState.isSavingProfile,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("save_profile_button"),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                if (uiState.isSavingProfile) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Text("Saving Profile...")
                                } else {
                                    Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Save Profile Changes")
                                }
                            }
                        }
                    }

                    // Collapsible Secure Change Password Card
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                                RoundedCornerShape(22.dp),
                            ),
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { passwordSectionExpanded = !passwordSectionExpanded }
                                    .testTag("toggle_change_password_section"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Security,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                    Column {
                                        Text(
                                            text = "Change Password",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            text = "Re-authenticates your session before updating credentials",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                Icon(
                                    imageVector = if (passwordSectionExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                    contentDescription = if (passwordSectionExpanded) "Collapse password form" else "Expand password form",
                                )
                            }

                            AnimatedVisibility(visible = passwordSectionExpanded) {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    if (!uiState.hasPasswordProvider) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Text(
                                                text = "You signed in with Google Sign-In. Manage your password directly through your Google Account security settings.",
                                                style = MaterialTheme.typography.bodyMedium,
                                                modifier = Modifier.padding(12.dp),
                                            )
                                        }
                                    } else {
                                        AnimatedVisibility(visible = uiState.passwordError != null) {
                                            Surface(
                                                color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("password_error_banner"),
                                            ) {
                                                Text(
                                                    text = uiState.passwordError.orEmpty(),
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.padding(12.dp),
                                                )
                                            }
                                        }

                                        OutlinedTextField(
                                            value = uiState.currentPassword,
                                            onValueChange = onCurrentPasswordChange,
                                            label = { Text("Current Password") },
                                            leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                                            trailingIcon = {
                                                IconButton(onClick = { showCurrentPass = !showCurrentPass }) {
                                                    Icon(
                                                        imageVector = if (showCurrentPass) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                                        contentDescription = "Toggle current password visibility",
                                                    )
                                                }
                                            },
                                            singleLine = true,
                                            visualTransformation = if (showCurrentPass) VisualTransformation.None else PasswordVisualTransformation(),
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("current_password_input"),
                                        )

                                        OutlinedTextField(
                                            value = uiState.newPassword,
                                            onValueChange = onNewPasswordChange,
                                            label = { Text("New Password") },
                                            supportingText = { Text("Min 8 characters, including at least 1 letter and 1 number") },
                                            leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                                            trailingIcon = {
                                                IconButton(onClick = { showNewPass = !showNewPass }) {
                                                    Icon(
                                                        imageVector = if (showNewPass) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                                        contentDescription = "Toggle new password visibility",
                                                    )
                                                }
                                            },
                                            singleLine = true,
                                            visualTransformation = if (showNewPass) VisualTransformation.None else PasswordVisualTransformation(),
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("new_password_input"),
                                        )

                                        OutlinedTextField(
                                            value = uiState.confirmNewPassword,
                                            onValueChange = onConfirmNewPasswordChange,
                                            label = { Text("Confirm New Password") },
                                            leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                                            trailingIcon = {
                                                IconButton(onClick = { showConfirmPass = !showConfirmPass }) {
                                                    Icon(
                                                        imageVector = if (showConfirmPass) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                                        contentDescription = "Toggle confirm password visibility",
                                                    )
                                                }
                                            },
                                            singleLine = true,
                                            visualTransformation = if (showConfirmPass) VisualTransformation.None else PasswordVisualTransformation(),
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("confirm_new_password_input"),
                                        )

                                        OutlinedButton(
                                            onClick = onChangePassword,
                                            enabled = !uiState.isChangingPassword,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(50.dp)
                                                .testTag("update_password_button"),
                                            shape = RoundedCornerShape(14.dp),
                                        ) {
                                            if (uiState.isChangingPassword) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(18.dp),
                                                    strokeWidth = 2.dp,
                                                )
                                                Spacer(Modifier.width(10.dp))
                                                Text("Updating Password...")
                                            } else {
                                                Text("Update Password")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}
