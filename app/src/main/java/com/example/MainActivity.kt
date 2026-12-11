package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.data.firebase.AuthRepository
import com.example.data.firebase.SecondaryAuthHelper
import com.example.data.firebase.SmartHomeRepository
import com.example.ui.screens.AdminDashboardScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.DeviceConfigurationScreen
import com.example.ui.screens.EditProfileScreen
import com.example.ui.screens.FamilyManagementScreen
import com.example.ui.screens.NodeCodeViewerScreen
import com.example.ui.theme.MyLoveHomeTheme
import com.example.ui.viewmodel.AdminViewModel
import com.example.ui.viewmodel.AuthViewModel
import com.example.ui.viewmodel.DeviceControlViewModel
import com.example.ui.viewmodel.DeviceOnboardingViewModel
import com.example.ui.viewmodel.FamilyViewModel
import com.example.ui.viewmodel.HomeUiState
import com.example.ui.viewmodel.HomeViewModel
import com.example.ui.viewmodel.ProfileViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MyLoveHomeTheme {
                MyLoveHomeApp()
            }
        }
    }
}

private fun FirebaseAuth.authStateFlow(): Flow<FirebaseUser?> = callbackFlow {
    val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
        trySend(firebaseAuth.currentUser)
    }
    addAuthStateListener(listener)
    awaitClose { removeAuthStateListener(listener) }
}

@Composable
fun MyLoveHomeApp() {
    val context = LocalContext.current
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val auth = Firebase.auth
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)

    val authViewModel: AuthViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val dbId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(dbId)
                val smartHomeRepo = SmartHomeRepository(db)
                val authRepo = AuthRepository(
                    db = db,
                    smartHomeRepository = smartHomeRepo,
                    secondaryAuthHelper = SecondaryAuthHelper(app.applicationContext),
                )
                AuthViewModel(
                    repository = smartHomeRepo,
                    authRepository = authRepo,
                )
            }
        }
    )
    val authUiState by authViewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        authViewModel.attemptAutoSignIn(context, credentialManager)
    }

    LaunchedEffect(currentUser?.uid) {
        val activeUser = currentUser
        if (activeUser != null) {
            authViewModel.onUserAuthenticated(activeUser, credentialManager)
        } else {
            authViewModel.stopSessionGuard()
        }
    }

    val user = currentUser
    when {
        user == null && !authUiState.isAdminBypassActive -> {
            AuthScreen(
                uiState = authUiState,
                onIdentifierChange = authViewModel::updateIdentifier,
                onPasswordChange = authViewModel::updatePassword,
                onCountryCodeChange = authViewModel::updateCountryCode,
                onUnifiedSignIn = authViewModel::signInWithIdentifierAndPassword,
                onGoogleSignIn = { cm -> authViewModel.onGoogleSignInClicked(context, cm) },
                onSendOtp = { authViewModel.sendPhoneOtp() },
                onVerifyOtp = { authViewModel.verifyPhoneOtp() },
                onPhoneChange = authViewModel::updatePhoneNumber,
                onOtpChange = authViewModel::updateOtpCode,
                onAdminBypass = { u, p -> authViewModel.attemptAdminBypass(u, p) },
            )
        }

        user == null && authUiState.isAdminBypassActive -> {
            val adminViewModel: AdminViewModel = viewModel(
                key = "admin_bypass",
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY])
                        val dbId = app.getString(R.string.firestore_database_id)
                        AdminViewModel(SmartHomeRepository(FirebaseFirestore.getInstance(dbId)))
                    }
                }
            )
            val adminUiState by adminViewModel.uiState.collectAsStateWithLifecycle()
            AdminDashboardScreen(
                uiState = adminUiState,
                events = adminViewModel.events,
                isBypassOnlyMode = true,
                onAssignDevice = adminViewModel::assignDeviceToUser,
                onToggleUserRole = adminViewModel::toggleUserRole,
                onResolveNotification = adminViewModel::resolveNotification,
                onBack = { authViewModel.exitAdminBypass() },
            )
        }

        else -> {
            val uid = user!!.uid
            key(uid) {
                val navController = rememberNavController()
                val homeViewModel: HomeViewModel = viewModel(
                    key = uid,
                    factory = viewModelFactory {
                        initializer {
                            val app = checkNotNull(this[APPLICATION_KEY])
                            val dbId = app.getString(R.string.firestore_database_id)
                            val db = FirebaseFirestore.getInstance(dbId)
                            HomeViewModel(SmartHomeRepository(db), uid)
                        }
                    }
                )
                val homeUiState by homeViewModel.uiState.collectAsStateWithLifecycle()
                val isBusy by homeViewModel.isBusy.collectAsStateWithLifecycle()

                val onboardingViewModel: DeviceOnboardingViewModel = viewModel(
                    key = "onboarding_$uid",
                    factory = viewModelFactory {
                        initializer {
                            val app = checkNotNull(this[APPLICATION_KEY])
                            val dbId = app.getString(R.string.firestore_database_id)
                            val db = FirebaseFirestore.getInstance(dbId)
                            DeviceOnboardingViewModel(SmartHomeRepository(db), app.applicationContext)
                        }
                    }
                )

                val deviceControlViewModel: DeviceControlViewModel = viewModel(
                    key = "control_$uid",
                    factory = viewModelFactory {
                        initializer {
                            val app = checkNotNull(this[APPLICATION_KEY])
                            val dbId = app.getString(R.string.firestore_database_id)
                            val db = FirebaseFirestore.getInstance(dbId)
                            DeviceControlViewModel(SmartHomeRepository(db), app.applicationContext)
                        }
                    }
                )
                val controlUiState by deviceControlViewModel.uiState.collectAsStateWithLifecycle()

                LaunchedEffect(homeUiState) {
                    val success = homeUiState as? HomeUiState.Success ?: return@LaunchedEffect
                    deviceControlViewModel.syncAndProbeDevices(
                        devices = success.devices,
                        isFromCache = success.isDevicesFromCache,
                        activityByDeviceId = success.deviceActivity,
                    )
                }

                val isCloudAdmin = authUiState.userProfile?.isAdmin == true ||
                    user.email.equals(ADMIN_EMAIL, ignoreCase = true)
                val isAnyAdmin = isCloudAdmin || authUiState.isAdminBypassActive
                val canManageFamily = authUiState.userProfile?.canManageFamily == true || isAnyAdmin

                NavHost(
                    navController = navController,
                    startDestination = ROUTE_DASHBOARD,
                ) {
                    composable(ROUTE_DASHBOARD) {
                        val successState = homeUiState as? HomeUiState.Success
                        val preferLocal = successState?.useLocalIpPreferred ?: true
                        DashboardScreen(
                            uiState = homeUiState,
                            controlUiState = controlUiState,
                            onboardingViewModel = onboardingViewModel,
                            currentUserId = uid,
                            isAdminUser = isAnyAdmin,
                            canManageFamily = canManageFamily,
                            isBusy = isBusy,
                            events = homeViewModel.events,
                            controlEvents = deviceControlViewModel.events,
                            onSelectRoom = homeViewModel::selectRoom,
                            onCreateRoom = homeViewModel::createRoom,
                            onToggleLocalIp = homeViewModel::setLocalIpPreferred,
                            onSaveDevice = homeViewModel::saveDevice,
                            onDeleteDevice = homeViewModel::deleteDevice,
                            onToggleRelay = { device, endpoint ->
                                val isCloudOnline = successState?.deviceActivity?.get(device.deviceId)?.isOnline
                                deviceControlViewModel.toggleRelayWithFallback(
                                    device = device,
                                    endpoint = endpoint,
                                    isCloudOnline = isCloudOnline,
                                    preferLocalWhenAvailable = preferLocal,
                                )
                            },
                            onReadAnalogA0 = { device, endpoint ->
                                val isCloudOnline = successState?.deviceActivity?.get(device.deviceId)?.isOnline
                                deviceControlViewModel.readAnalogA0WithFallback(
                                    device = device,
                                    endpoint = endpoint,
                                    isCloudOnline = isCloudOnline,
                                )
                            },
                            onDeleteEndpoint = homeViewModel::deleteEndpoint,
                            onProvisionBleNode = homeViewModel::provisionBleNodeToHome,
                            onLinkGoogleHome = homeViewModel::linkGoogleSmartHome,
                            onLinkAlexa = homeViewModel::linkAlexaSmartHome,
                            onRequestAdminSupport = homeViewModel::sendAdminAccessRequest,
                            onOpenPinConfig = { deviceId ->
                                navController.navigate(deviceConfigRoute(deviceId))
                            },
                            onOpenCodeViewer = { deviceId ->
                                navController.navigate(codeViewerRoute(deviceId))
                            },
                            onOpenProfile = { navController.navigate(ROUTE_EDIT_PROFILE) },
                            onOpenFamilyManagement = {
                                if (canManageFamily) {
                                    navController.navigate(ROUTE_FAMILY_MANAGEMENT)
                                }
                            },
                            onOpenAdminConsole = { navController.navigate(ROUTE_ADMIN) },
                            onSignOut = { authViewModel.signOut(credentialManager) },
                        )
                    }

                    composable(
                        route = ROUTE_DEVICE_CONFIG,
                        arguments = listOf(navArgument("deviceId") { type = NavType.StringType }),
                    ) { backStackEntry ->
                        val deviceId = backStackEntry.arguments?.getString("deviceId").orEmpty()
                        val successState = homeUiState as? HomeUiState.Success
                        val device = successState?.devices?.firstOrNull { it.deviceId == deviceId }
                        val deviceEndpoints = successState?.endpoints
                            ?.filter { it.deviceId == deviceId }
                            .orEmpty()

                        if (device == null) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator()
                            }
                        } else {
                            DeviceConfigurationScreen(
                                device = device,
                                existingEndpoints = deviceEndpoints,
                                isBusy = isBusy,
                                onSaveMappings = { mappings, deletedIds ->
                                    homeViewModel.saveDeviceApplianceMappings(
                                        deviceId = deviceId,
                                        existingEndpoints = deviceEndpoints,
                                        mappings = mappings,
                                        deletedEndpointIds = deletedIds,
                                        onComplete = {
                                            navController.navigate(codeViewerRoute(deviceId)) {
                                                popUpTo(ROUTE_DASHBOARD)
                                            }
                                        },
                                    )
                                },
                                onGenerateFirmwareClick = {
                                    navController.navigate(codeViewerRoute(deviceId))
                                },
                                onBack = { navController.popBackStack() },
                            )
                        }
                    }

                    composable(
                        route = ROUTE_CODE_VIEWER,
                        arguments = listOf(navArgument("deviceId") { type = NavType.StringType }),
                    ) { backStackEntry ->
                        val deviceId = backStackEntry.arguments?.getString("deviceId").orEmpty()
                        val successState = homeUiState as? HomeUiState.Success
                        val device = successState?.devices?.firstOrNull { it.deviceId == deviceId }
                        val deviceEndpoints = successState?.endpoints
                            ?.filter { it.deviceId == deviceId }
                            .orEmpty()

                        if (device == null) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator()
                            }
                        } else {
                            NodeCodeViewerScreen(
                                device = device,
                                endpoints = deviceEndpoints,
                                onEditMappings = {
                                    navController.navigate(deviceConfigRoute(deviceId))
                                },
                                onBack = { navController.popBackStack() },
                            )
                        }
                    }

                    composable(ROUTE_EDIT_PROFILE) {
                        val profileViewModel: ProfileViewModel = viewModel(
                            key = "profile_$uid",
                            factory = viewModelFactory {
                                initializer {
                                    val app = checkNotNull(this[APPLICATION_KEY])
                                    val dbId = app.getString(R.string.firestore_database_id)
                                    val db = FirebaseFirestore.getInstance(dbId)
                                    val smartHomeRepo = SmartHomeRepository(db)
                                    val authRepo = AuthRepository(
                                        db = db,
                                        smartHomeRepository = smartHomeRepo,
                                        secondaryAuthHelper = SecondaryAuthHelper(app.applicationContext),
                                    )
                                    ProfileViewModel(
                                        smartHomeRepository = smartHomeRepo,
                                        authRepository = authRepo,
                                        currentUserId = uid,
                                    )
                                }
                            }
                        )
                        val profileUiState by profileViewModel.uiState.collectAsStateWithLifecycle()
                        EditProfileScreen(
                            uiState = profileUiState,
                            events = profileViewModel.events,
                            onFirstNameChange = profileViewModel::updateFirstName,
                            onLastNameChange = profileViewModel::updateLastName,
                            onPhoneChange = profileViewModel::updatePhoneNumber,
                            onCountryCodeChange = profileViewModel::updateCountryCode,
                            onSaveProfile = profileViewModel::saveProfile,
                            onCurrentPasswordChange = profileViewModel::updateCurrentPassword,
                            onNewPasswordChange = profileViewModel::updateNewPassword,
                            onConfirmNewPasswordChange = profileViewModel::updateConfirmNewPassword,
                            onChangePassword = profileViewModel::changePassword,
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(ROUTE_FAMILY_MANAGEMENT) {
                        LaunchedEffect(canManageFamily) {
                            if (!canManageFamily) {
                                navController.popBackStack()
                            }
                        }
                        if (canManageFamily) {
                            val familyViewModel: FamilyViewModel = viewModel(
                                key = "family_$uid",
                                factory = viewModelFactory {
                                    initializer {
                                        val app = checkNotNull(this[APPLICATION_KEY])
                                        val dbId = app.getString(R.string.firestore_database_id)
                                        val db = FirebaseFirestore.getInstance(dbId)
                                        val smartHomeRepo = SmartHomeRepository(db)
                                        val authRepo = AuthRepository(
                                            db = db,
                                            smartHomeRepository = smartHomeRepo,
                                            secondaryAuthHelper = SecondaryAuthHelper(app.applicationContext),
                                        )
                                        FamilyViewModel(
                                            smartHomeRepository = smartHomeRepo,
                                            authRepository = authRepo,
                                            ownerUid = uid,
                                        )
                                    }
                                }
                            )
                            val familyUiState by familyViewModel.uiState.collectAsStateWithLifecycle()
                            FamilyManagementScreen(
                                uiState = familyUiState,
                                events = familyViewModel.events,
                                onAddMember = familyViewModel::addFamilyMember,
                                onClearDialogError = familyViewModel::clearDialogError,
                                onToggleMemberActive = familyViewModel::toggleMemberActive,
                                onRemoveMember = familyViewModel::removeMember,
                                onBack = { navController.popBackStack() },
                            )
                        }
                    }

                    composable(ROUTE_ADMIN) {
                        val adminViewModel: AdminViewModel = viewModel(
                            key = "admin_$uid",
                            factory = viewModelFactory {
                                initializer {
                                    val app = checkNotNull(this[APPLICATION_KEY])
                                    val dbId = app.getString(R.string.firestore_database_id)
                                    AdminViewModel(SmartHomeRepository(FirebaseFirestore.getInstance(dbId)))
                                }
                            }
                        )
                        val adminUiState by adminViewModel.uiState.collectAsStateWithLifecycle()

                        DisposableEffect(isCloudAdmin) {
                            adminViewModel.startCloudObservationIfAuthorized(isCloudAdmin)
                            onDispose {}
                        }

                        AdminDashboardScreen(
                            uiState = adminUiState,
                            events = adminViewModel.events,
                            isBypassOnlyMode = !isCloudAdmin,
                            onAssignDevice = adminViewModel::assignDeviceToUser,
                            onToggleUserRole = adminViewModel::toggleUserRole,
                            onResolveNotification = adminViewModel::resolveNotification,
                            onBack = { navController.popBackStack() },
                        )
                    }
                }
            }
        }
    }
}

private const val ROUTE_DASHBOARD = "dashboard"
private const val ROUTE_ADMIN = "admin"
private const val ROUTE_EDIT_PROFILE = "edit_profile"
private const val ROUTE_FAMILY_MANAGEMENT = "family_management"
private const val ROUTE_DEVICE_CONFIG = "device_config/{deviceId}"
private const val ROUTE_CODE_VIEWER = "code_viewer/{deviceId}"

private fun deviceConfigRoute(deviceId: String): String = "device_config/$deviceId"
private fun codeViewerRoute(deviceId: String): String = "code_viewer/$deviceId"
private const val ADMIN_EMAIL = "pritammahapatra2050@gmail.com"
