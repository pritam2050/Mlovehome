package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.firebase.SmartHomeRepository
import com.example.data.model.AdminNotification
import com.example.data.model.Device
import com.example.data.model.UserProfile
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AdminUiState(
    val isLoading: Boolean = false,
    val isCloudSynced: Boolean = false,
    val unassignedDevices: List<Device> = emptyList(),
    val users: List<UserProfile> = emptyList(),
    val notifications: List<AdminNotification> = emptyList(),
    val errorMessage: String? = null,
)

class AdminViewModel(
    private val repository: SmartHomeRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AdminUiState())
    val uiState: StateFlow<AdminUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private var observingCloud = false

    fun startCloudObservationIfAuthorized(isCloudAdmin: Boolean) {
        if (!isCloudAdmin || Firebase.auth.currentUser == null) {
            _uiState.update {
                it.copy(
                    isLoading = false,
                    isCloudSynced = false,
                    errorMessage = null,
                )
            }
            return
        }
        if (observingCloud) return
        observingCloud = true
        _uiState.update { it.copy(isLoading = true, errorMessage = null) }

        viewModelScope.launch {
            combine(
                repository.observeUnassignedDevices(),
                repository.observeAllUsers(),
                repository.observeAdminNotifications(),
            ) { unassigned, users, notifications ->
                AdminUiState(
                    isLoading = false,
                    isCloudSynced = true,
                    unassignedDevices = unassigned,
                    users = users.sortedBy { it.email },
                    notifications = notifications.sortedBy { it.resolved },
                    errorMessage = null,
                )
            }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val root = firestoreError ?: error
                    Log.w(TAG, "Admin cloud observation unavailable", root)
                    observingCloud = false
                    emit(
                        AdminUiState(
                            isLoading = false,
                            isCloudSynced = false,
                            errorMessage = root.message ?: "Admin Firestore sync requires Google Admin claim.",
                        )
                    )
                }
                .collect { state ->
                    _uiState.value = state
                }
        }
    }

    fun assignDeviceToUser(deviceId: String, targetUserId: String, targetRoomId: String) {
        if (targetUserId.isBlank() || targetRoomId.isBlank()) {
            _events.tryEmit("Target User UID and Room ID are required.")
            return
        }
        viewModelScope.launch {
            if (Firebase.auth.currentUser != null && _uiState.value.isCloudSynced) {
                repository.assignUnassignedDevice(deviceId, targetUserId.trim(), targetRoomId.trim())
                    .onSuccess { _events.tryEmit("Assigned node $deviceId to user $targetUserId.") }
                    .onFailure { _events.tryEmit(it.localizedMessage ?: "Failed to assign node") }
            } else {
                _events.tryEmit("Sign in with an authorized Google Admin account to commit cloud assignments.")
            }
        }
    }

    fun toggleUserRole(user: UserProfile) {
        val nextRole = if (user.isAdmin) UserProfile.ROLE_OWNER else UserProfile.ROLE_ADMIN
        viewModelScope.launch {
            if (Firebase.auth.currentUser != null && _uiState.value.isCloudSynced) {
                repository.updateUserRole(user.uid, nextRole)
                    .onSuccess { _events.tryEmit("Updated ${user.email} role to $nextRole.") }
                    .onFailure { _events.tryEmit(it.localizedMessage ?: "Failed to update role") }
            } else {
                _events.tryEmit("Sign in with an authorized Google Admin account to modify RBAC roles.")
            }
        }
    }

    fun resolveNotification(notification: AdminNotification) {
        viewModelScope.launch {
            if (Firebase.auth.currentUser != null && _uiState.value.isCloudSynced) {
                repository.resolveAdminNotification(notification.notificationId, !notification.resolved)
                    .onSuccess {
                        _events.tryEmit(
                            if (!notification.resolved) "Notification marked resolved." else "Notification reopened."
                        )
                    }
                    .onFailure { _events.tryEmit(it.localizedMessage ?: "Failed updating notification") }
            } else {
                _events.tryEmit("Sign in with an authorized Google Admin account to update alerts.")
            }
        }
    }

    private companion object {
        const val TAG = "AdminVM"
    }
}
