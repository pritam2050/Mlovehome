package com.example.ui.viewmodel

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.firebase.AuthRepository
import com.example.data.firebase.SessionStatus
import com.example.data.firebase.SmartHomeRepository
import com.example.data.model.PhoneNumberUtils
import com.example.data.model.UserProfile
import com.example.data.remote.CloudFunctionsApi
import com.example.data.remote.NetworkModule
import com.example.data.remote.SendOtpRequest
import com.example.data.remote.VerifyOtpRequest
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

data class AuthUiState(
    val isLoading: Boolean = false,
    val isAdminBypassActive: Boolean = false,
    val identifier: String = "",
    val password: String = "",
    val countryCode: String = PhoneNumberUtils.DEFAULT_COUNTRY_CODE,
    val authError: String? = null,
    val infoMessage: String? = null,
    val phoneNumber: String = "",
    val otpCode: String = "",
    val isOtpSent: Boolean = false,
    val isOtpVerified: Boolean = false,
    val isOtpBusy: Boolean = false,
    val userProfile: UserProfile? = null,
)

class AuthViewModel(
    private val repository: SmartHomeRepository,
    private val authRepository: AuthRepository,
    private val cloudFunctionsApi: CloudFunctionsApi = NetworkModule.cloudFunctionsApi,
) : ViewModel() {

    private val auth = Firebase.auth

    private val _uiState = MutableStateFlow(AuthUiState())
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    private var sessionObserverJob: Job? = null

    fun updateIdentifier(value: String) {
        _uiState.update { it.copy(identifier = value, authError = null) }
    }

    fun updatePassword(value: String) {
        _uiState.update { it.copy(password = value, authError = null) }
    }

    fun updateCountryCode(code: String) {
        _uiState.update { it.copy(countryCode = code, authError = null) }
    }

    /**
     * Unified Email OR Mobile Number + Password sign-in.
     */
    fun signInWithIdentifierAndPassword() {
        val current = _uiState.value
        val identifier = current.identifier.trim()
        val password = current.password

        if (identifier.isBlank()) {
            _uiState.update { it.copy(authError = "Enter your email address or mobile number.") }
            return
        }
        if (password.isBlank()) {
            _uiState.update { it.copy(authError = "Enter your password.") }
            return
        }

        _uiState.update { it.copy(isLoading = true, authError = null, infoMessage = null) }

        viewModelScope.launch {
            authRepository.signInWithIdentifierAndPassword(
                identifier = identifier,
                password = password,
                defaultCountryCode = current.countryCode,
            ).onSuccess { profile ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        password = "",
                        userProfile = profile,
                        authError = null,
                    )
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        authError = authRepository.mapAuthErrorMessage(error),
                    )
                }
            }
        }
    }

    /**
     * Called when FirebaseAuth reports an authenticated [FirebaseUser].
     * Ensures profile exists, backfills owner `homeId` if needed, verifies `isActive == true`,
     * and attaches a live Firestore snapshot listener on `users/{uid}` to instantly revoke
     * access if the Home Owner disables or removes the account.
     */
    fun onUserAuthenticated(user: FirebaseUser, credentialManager: CredentialManager? = null) {
        viewModelScope.launch {
            val email = user.email.orEmpty()
            authRepository.ensureOwnerProfileHealed(
                uid = user.uid,
                email = email,
                displayName = user.displayName,
            ).onSuccess { profile ->
                if (!profile.isActive || (profile.isFamilyMember && profile.homeId.isBlank())) {
                    forceRevokedSignOut(
                        credentialManager = credentialManager,
                        reason = AuthRepository.REVOKED_MESSAGE,
                    )
                    return@onSuccess
                }
                _uiState.update { it.copy(userProfile = profile, authError = null) }
                if (profile.canManageFamily) {
                    repository.backfillOwnerHomeIdIfNeeded(user.uid)
                }
                startLiveSessionGuard(user.uid, credentialManager)
            }.onFailure { err ->
                Log.w(TAG, "Profile auto-heal warning: ${err.message}")
                startLiveSessionGuard(user.uid, credentialManager)
            }
        }
    }

    private fun startLiveSessionGuard(uid: String, credentialManager: CredentialManager?) {
        sessionObserverJob?.cancel()
        sessionObserverJob = viewModelScope.launch {
            authRepository.observeSessionStatus(uid).collect { status ->
                when (status) {
                    SessionStatus.Loading -> Unit
                    is SessionStatus.Active -> {
                        _uiState.update { it.copy(userProfile = status.profile) }
                    }
                    is SessionStatus.Revoked -> {
                        forceRevokedSignOut(
                            credentialManager = credentialManager,
                            reason = status.reason,
                        )
                    }
                }
            }
        }
    }

    fun stopSessionGuard() {
        sessionObserverJob?.cancel()
        sessionObserverJob = null
    }

    fun forceRevokedSignOut(credentialManager: CredentialManager?, reason: String) {
        stopSessionGuard()
        viewModelScope.launch {
            withContext(NonCancellable) {
                if (credentialManager != null) {
                    runCatching {
                        credentialManager.clearCredentialState(ClearCredentialStateRequest())
                    }
                }
                auth.signOut()
                _uiState.value = AuthUiState(authError = reason)
            }
        }
    }

    fun attemptAutoSignIn(context: Context, credentialManager: CredentialManager) {
        if (auth.currentUser != null) {
            auth.currentUser?.let { onUserAuthenticated(it, credentialManager) }
            return
        }
        val clientId = try {
            context.getString(R.string.default_web_client_id)
        } catch (_: Exception) {
            return
        }

        val googleIdOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(true)
            .setServerClientId(clientId)
            .setAutoSelectEnabled(true)
            .build()

        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()

        viewModelScope.launch {
            try {
                val result = credentialManager.getCredential(context, request)
                val credential = result.credential
                if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val googleIdToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
                    val authCredential = GoogleAuthProvider.getCredential(googleIdToken, null)
                    val authResult = auth.signInWithCredential(authCredential).await()
                    authResult.user?.let { onUserAuthenticated(it, credentialManager) }
                }
            } catch (e: Exception) {
                Log.d(TAG, "Silent auto sign-in unavailable: ${e.message}")
            }
        }
    }

    fun onGoogleSignInClicked(context: Context, credentialManager: CredentialManager) {
        val clientId = try {
            context.getString(R.string.default_web_client_id)
        } catch (_: Exception) {
            _uiState.update {
                it.copy(
                    isLoading = false,
                    authError = "Google Sign-In configuration missing: default_web_client_id not found."
                )
            }
            return
        }

        val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(signInOption)
            .build()

        _uiState.update { it.copy(isLoading = true, authError = null, infoMessage = null) }

        viewModelScope.launch {
            try {
                val result = credentialManager.getCredential(context as Activity, request)
                val credential = result.credential
                if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val googleIdToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
                    val authCredential = GoogleAuthProvider.getCredential(googleIdToken, null)
                    val authResult = auth.signInWithCredential(authCredential).await()
                    authResult.user?.let { onUserAuthenticated(it, credentialManager) }
                    _uiState.update { it.copy(isLoading = false, authError = null) }
                } else {
                    _uiState.update {
                        it.copy(isLoading = false, authError = "Unexpected credential type returned.")
                    }
                }
            } catch (e: GetCredentialCancellationException) {
                Log.w(TAG, "Google Sign-In cancelled or dismissed: ${e.message}", e)
                _uiState.update { it.copy(isLoading = false) }
            } catch (e: Exception) {
                Log.e(TAG, "Google Sign-In failed", e)
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        authError = e.localizedMessage ?: "Google Sign-In failed."
                    )
                }
            }
        }
    }

    fun attemptAdminBypass(username: String, password: String): Boolean {
        return if (username.trim() == ADMIN_BYPASS_USER && password == ADMIN_BYPASS_PASS) {
            _uiState.update {
                it.copy(
                    isAdminBypassActive = true,
                    authError = null,
                    infoMessage = "Admin RBAC session unlocked."
                )
            }
            true
        } else {
            _uiState.update {
                it.copy(
                    authError = "Invalid admin credentials. Public registration is disabled."
                )
            }
            false
        }
    }

    fun exitAdminBypass() {
        _uiState.update { it.copy(isAdminBypassActive = false) }
    }

    fun updatePhoneNumber(value: String) {
        _uiState.update { it.copy(phoneNumber = value, authError = null) }
    }

    fun updateOtpCode(value: String) {
        _uiState.update { it.copy(otpCode = value, authError = null) }
    }

    fun sendPhoneOtp() {
        val phone = _uiState.value.phoneNumber.trim()
        if (phone.length < 8) {
            _uiState.update { it.copy(authError = "Enter a valid phone number with country code (e.g. +919876543210).") }
            return
        }
        _uiState.update { it.copy(isOtpBusy = true, authError = null, infoMessage = null) }
        viewModelScope.launch {
            try {
                val response = cloudFunctionsApi.sendPhoneOtp(
                    SendOtpRequest(phoneNumber = phone, uid = auth.currentUser?.uid)
                )
                _uiState.update {
                    it.copy(
                        isOtpBusy = false,
                        isOtpSent = true,
                        infoMessage = response.message.ifBlank { "OTP dispatched via verify-otp Cloud Function." }
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isOtpBusy = false,
                        authError = "verify-otp Cloud Function unreachable (${e.localizedMessage ?: "network error"}). Enable Phone Auth in Firebase Console for native SMS."
                    )
                }
            }
        }
    }

    fun verifyPhoneOtp() {
        val phone = _uiState.value.phoneNumber.trim()
        val code = _uiState.value.otpCode.trim()
        if (code.length < 4) {
            _uiState.update { it.copy(authError = "Enter the verification code received via SMS.") }
            return
        }
        _uiState.update { it.copy(isOtpBusy = true, authError = null, infoMessage = null) }
        viewModelScope.launch {
            try {
                val response = cloudFunctionsApi.verifyPhoneOtp(
                    VerifyOtpRequest(phoneNumber = phone, otpCode = code, uid = auth.currentUser?.uid)
                )
                if (response.verified || response.success) {
                    val uid = auth.currentUser?.uid
                    if (uid != null) {
                        repository.updatePhoneVerification(uid, phone, true)
                    }
                    _uiState.update {
                        it.copy(
                            isOtpBusy = false,
                            isOtpVerified = true,
                            infoMessage = "Phone number verified via verify-otp Cloud Function."
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isOtpBusy = false,
                            authError = response.message.ifBlank { "Invalid OTP code." }
                        )
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isOtpBusy = false,
                        authError = "OTP verification failed: ${e.localizedMessage ?: "Cloud Function unreachable"}"
                    )
                }
            }
        }
    }

    fun clearMessages() {
        _uiState.update { it.copy(authError = null, infoMessage = null) }
    }

    fun signOut(credentialManager: CredentialManager) {
        stopSessionGuard()
        viewModelScope.launch {
            withContext(NonCancellable) {
                try {
                    credentialManager.clearCredentialState(ClearCredentialStateRequest())
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to clear credential state: ${e.message}")
                } finally {
                    auth.signOut()
                    _uiState.value = AuthUiState()
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        stopSessionGuard()
    }

    companion object {
        private const val TAG = "AuthVM"
        private const val ADMIN_BYPASS_USER = "ADMIN"
        private const val ADMIN_BYPASS_PASS = "Mahapatra\$098"
    }
}
