package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.firebase.AuthRepository
import com.example.data.firebase.SmartHomeRepository
import com.example.data.model.PhoneNumberUtils
import com.example.data.model.UserProfile
import com.google.firebase.Firebase
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ProfileUiState(
    val isLoading: Boolean = true,
    val profile: UserProfile? = null,
    val firstName: String = "",
    val lastName: String = "",
    val phoneNumber: String = "",
    val countryCode: String = PhoneNumberUtils.DEFAULT_COUNTRY_CODE,
    val email: String = "",
    val hasPasswordProvider: Boolean = false,
    val isSavingProfile: Boolean = false,
    val profileError: String? = null,
    val currentPassword: String = "",
    val newPassword: String = "",
    val confirmNewPassword: String = "",
    val isChangingPassword: Boolean = false,
    val passwordError: String? = null,
)

class ProfileViewModel(
    private val smartHomeRepository: SmartHomeRepository,
    private val authRepository: AuthRepository,
    private val currentUserId: String,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ProfileUiState())
    val uiState: StateFlow<ProfileUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private var initializedFormFromServer = false

    init {
        val firebaseUser = Firebase.auth.currentUser
        val hasPassword = firebaseUser?.providerData?.any {
            it.providerId == EmailAuthProvider.PROVIDER_ID
        } ?: false
        _uiState.update {
            it.copy(
                email = firebaseUser?.email.orEmpty(),
                hasPasswordProvider = hasPassword,
            )
        }

        viewModelScope.launch {
            smartHomeRepository.observeUserProfile(currentUserId).collect { profile ->
                if (profile != null) {
                    _uiState.update { state ->
                        if (!initializedFormFromServer) {
                            initializedFormFromServer = true
                            val parts = splitFallbackName(profile)
                            state.copy(
                                isLoading = false,
                                profile = profile,
                                firstName = profile.firstName.ifBlank { parts.first },
                                lastName = profile.lastName.ifBlank { parts.second },
                                phoneNumber = profile.phoneNumber,
                                email = profile.email.ifBlank { state.email },
                            )
                        } else {
                            state.copy(
                                isLoading = false,
                                profile = profile,
                                email = profile.email.ifBlank { state.email },
                            )
                        }
                    }
                } else {
                    _uiState.update { it.copy(isLoading = false) }
                }
            }
        }
    }

    fun updateFirstName(value: String) {
        _uiState.update { it.copy(firstName = value, profileError = null) }
    }

    fun updateLastName(value: String) {
        _uiState.update { it.copy(lastName = value, profileError = null) }
    }

    fun updatePhoneNumber(value: String) {
        _uiState.update { it.copy(phoneNumber = value, profileError = null) }
    }

    fun updateCountryCode(code: String) {
        _uiState.update { it.copy(countryCode = code, profileError = null) }
    }

    fun updateCurrentPassword(value: String) {
        _uiState.update { it.copy(currentPassword = value, passwordError = null) }
    }

    fun updateNewPassword(value: String) {
        _uiState.update { it.copy(newPassword = value, passwordError = null) }
    }

    fun updateConfirmNewPassword(value: String) {
        _uiState.update { it.copy(confirmNewPassword = value, passwordError = null) }
    }

    fun saveProfile() {
        val state = _uiState.value
        val currentProfile = state.profile ?: UserProfile(
            id = currentUserId,
            uid = currentUserId,
            email = state.email,
            homeId = currentUserId,
        )

        if (state.firstName.trim().isBlank()) {
            _uiState.update { it.copy(profileError = "First name cannot be empty.") }
            return
        }
        if (state.lastName.trim().isBlank()) {
            _uiState.update { it.copy(profileError = "Last name cannot be empty.") }
            return
        }
        if (state.phoneNumber.isNotBlank() &&
            PhoneNumberUtils.normalize(state.phoneNumber, state.countryCode) == null
        ) {
            _uiState.update {
                it.copy(profileError = "Enter a valid mobile number (e.g. 9876543210 or +919876543210).")
            }
            return
        }

        _uiState.update { it.copy(isSavingProfile = true, profileError = null) }

        viewModelScope.launch {
            authRepository.updateUserProfile(
                currentProfile = currentProfile,
                firstName = state.firstName,
                lastName = state.lastName,
                phoneInput = state.phoneNumber,
                defaultCountryCode = state.countryCode,
            ).onSuccess { updated ->
                _uiState.update {
                    it.copy(
                        isSavingProfile = false,
                        profile = updated,
                        firstName = updated.firstName,
                        lastName = updated.lastName,
                        phoneNumber = updated.phoneNumber,
                        profileError = null,
                    )
                }
                _events.tryEmit("Profile updated successfully.")
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isSavingProfile = false,
                        profileError = authRepository.mapAuthErrorMessage(err),
                    )
                }
            }
        }
    }

    fun changePassword() {
        val state = _uiState.value
        if (state.currentPassword.isBlank()) {
            _uiState.update { it.copy(passwordError = "Enter your current password.") }
            return
        }
        PhoneNumberUtils.validatePassword(state.newPassword)?.let { msg ->
            _uiState.update { it.copy(passwordError = msg) }
            return
        }
        if (state.newPassword != state.confirmNewPassword) {
            _uiState.update { it.copy(passwordError = "New passwords do not match.") }
            return
        }

        _uiState.update { it.copy(isChangingPassword = true, passwordError = null) }

        viewModelScope.launch {
            authRepository.changePassword(
                currentPassword = state.currentPassword,
                newPassword = state.newPassword,
                confirmPassword = state.confirmNewPassword,
            ).onSuccess {
                _uiState.update {
                    it.copy(
                        isChangingPassword = false,
                        currentPassword = "",
                        newPassword = "",
                        confirmNewPassword = "",
                        passwordError = null,
                    )
                }
                _events.tryEmit("Password updated securely.")
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isChangingPassword = false,
                        passwordError = authRepository.mapAuthErrorMessage(err),
                    )
                }
            }
        }
    }

    private fun splitFallbackName(profile: UserProfile): Pair<String, String> {
        val raw = profile.displayName.orEmpty().trim()
        val parts = raw.split(Regex("\\s+")).filter { it.isNotBlank() }
        return when {
            parts.isEmpty() -> "" to ""
            parts.size == 1 -> parts[0] to ""
            else -> parts.first() to parts.drop(1).joinToString(" ")
        }
    }
}
