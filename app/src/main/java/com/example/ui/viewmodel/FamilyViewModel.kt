package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.firebase.AuthRepository
import com.example.data.firebase.SmartHomeRepository
import com.example.data.model.PhoneNumberUtils
import com.example.data.model.UserProfile
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class FamilyUiState(
    val isLoading: Boolean = true,
    val ownerProfile: UserProfile? = null,
    val members: List<UserProfile> = emptyList(),
    val isCreatingMember: Boolean = false,
    val busyMemberUid: String? = null,
    val errorMessage: String? = null,
    val dialogError: String? = null,
)

class FamilyViewModel(
    private val smartHomeRepository: SmartHomeRepository,
    private val authRepository: AuthRepository,
    private val ownerUid: String,
) : ViewModel() {

    private val _uiState = MutableStateFlow(FamilyUiState())
    val uiState: StateFlow<FamilyUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events: SharedFlow<String> = _events.asSharedFlow()

    init {
        viewModelScope.launch {
            smartHomeRepository.observeUserProfile(ownerUid).collect { profile ->
                _uiState.update { it.copy(ownerProfile = profile) }
            }
        }

        viewModelScope.launch {
            authRepository.observeFamilyMembers(ownerUid)
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    Log.w(TAG, "Family member observer error", error)
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = (firestoreError ?: error).localizedMessage
                                ?: "Unable to load family members.",
                        )
                    }
                }
                .collect { members ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            members = members,
                            errorMessage = null,
                        )
                    }
                }
        }
    }

    fun clearDialogError() {
        _uiState.update { it.copy(dialogError = null) }
    }

    fun addFamilyMember(
        firstName: String,
        lastName: String,
        email: String,
        phoneInput: String,
        countryCode: String,
        password: String,
        confirmPassword: String,
        onSuccess: () -> Unit,
    ) {
        val owner = _uiState.value.ownerProfile ?: UserProfile(
            id = ownerUid,
            uid = ownerUid,
            homeId = ownerUid,
            role = UserProfile.ROLE_OWNER,
        )

        if (firstName.trim().isBlank() || lastName.trim().isBlank()) {
            _uiState.update { it.copy(dialogError = "First name and last name are required.") }
            return
        }
        if (!PhoneNumberUtils.isValidEmail(email)) {
            _uiState.update { it.copy(dialogError = "Enter a valid email address.") }
            return
        }
        if (PhoneNumberUtils.normalize(phoneInput, countryCode) == null) {
            _uiState.update {
                it.copy(dialogError = "Enter a valid mobile number (e.g. 9876543210 or +919876543210).")
            }
            return
        }
        PhoneNumberUtils.validatePassword(password)?.let { msg ->
            _uiState.update { it.copy(dialogError = msg) }
            return
        }
        if (password != confirmPassword) {
            _uiState.update { it.copy(dialogError = "Passwords do not match.") }
            return
        }

        _uiState.update { it.copy(isCreatingMember = true, dialogError = null) }

        viewModelScope.launch {
            authRepository.addFamilyMember(
                ownerProfile = owner,
                firstName = firstName,
                lastName = lastName,
                email = email,
                phoneInput = phoneInput,
                password = password,
                confirmPassword = confirmPassword,
                defaultCountryCode = countryCode,
            ).onSuccess {
                _uiState.update { it.copy(isCreatingMember = false, dialogError = null) }
                _events.tryEmit("${firstName.trim()} added to your home with full room & device access.")
                onSuccess()
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isCreatingMember = false,
                        dialogError = authRepository.mapAuthErrorMessage(err),
                    )
                }
            }
        }
    }

    fun toggleMemberActive(member: UserProfile) {
        val targetUid = member.uid.ifBlank { member.id }
        val nextActive = !member.isActive
        viewModelScope.launch {
            _uiState.update { it.copy(busyMemberUid = targetUid) }
            authRepository.setFamilyMemberActive(targetUid, nextActive)
                .onSuccess {
                    _events.tryEmit(
                        if (nextActive) {
                            "Re-enabled home access for ${member.fullName}."
                        } else {
                            "Suspended home access for ${member.fullName}."
                        }
                    )
                }
                .onFailure { err ->
                    _events.tryEmit(authRepository.mapAuthErrorMessage(err))
                }
            _uiState.update { it.copy(busyMemberUid = null) }
        }
    }

    fun removeMember(member: UserProfile) {
        val targetUid = member.uid.ifBlank { member.id }
        viewModelScope.launch {
            _uiState.update { it.copy(busyMemberUid = targetUid) }
            authRepository.removeFamilyMember(member)
                .onSuccess {
                    _events.tryEmit("Removed ${member.fullName} and revoked all home access.")
                }
                .onFailure { err ->
                    _events.tryEmit(authRepository.mapAuthErrorMessage(err))
                }
            _uiState.update { it.copy(busyMemberUid = null) }
        }
    }

    companion object {
        private const val TAG = "FamilyVM"
    }
}
