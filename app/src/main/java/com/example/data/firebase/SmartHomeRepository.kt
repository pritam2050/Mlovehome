package com.example.data.firebase

import android.content.Context
import com.example.R
import com.example.data.model.AdminNotification
import com.example.data.model.Device
import com.example.data.model.Endpoint
import com.example.data.model.Room
import com.example.data.model.UserProfile
import com.example.firmware.FirmwareGenerator
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

data class DevicesSnapshot(
    val devices: List<Device>,
    val isFromCache: Boolean,
)

class SmartHomeRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        db = FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in before accessing Firestore.")
    }

    // --- USERS COLLECTION ---

    fun observeUserProfile(uid: String): Flow<UserProfile?> = flow {
        val docRef = db.collection(COLLECTION_USERS).document(uid)
        emitAll(
            docRef.snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            UserProfile::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else {
                        null
                    }
                }
                .catch { error ->
                    rethrowIfFatalFirestoreError(error, OperationType.GET, docRef.path, uid)
                }
        )
    }

    suspend fun ensureUserProfile(
        uid: String,
        email: String,
        displayName: String?,
    ): Result<UserProfile> {
        val docRef = db.collection(COLLECTION_USERS).document(uid)
        val normalizedEmail = email.trim().lowercase()
        return try {
            val snapshot = docRef.get().await()
            if (snapshot.exists()) {
                val existing = snapshot.toObject(
                    UserProfile::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                ) ?: UserProfile(id = uid, uid = uid, email = normalizedEmail, homeId = uid)

                // Seamless migration for pre-existing Owner profiles missing homeId or using legacy "user" role
                val needsOwnerBackfill = !existing.isFamilyMember &&
                    (existing.homeId.isBlank() || existing.role == UserProfile.ROLE_USER)
                if (needsOwnerBackfill) {
                    val nameParts = splitDisplayName(existing.displayName ?: displayName)
                    val migratedRole = if (existing.isAdmin) UserProfile.ROLE_ADMIN else UserProfile.ROLE_OWNER
                    val patch = buildMap<String, Any> {
                        put("homeId", uid)
                        put("role", migratedRole)
                        put("isActive", true)
                        if (existing.firstName.isBlank() && nameParts.first.isNotBlank()) {
                            put("firstName", nameParts.first.take(60))
                        }
                        if (existing.lastName.isBlank() && nameParts.second.isNotBlank()) {
                            put("lastName", nameParts.second.take(60))
                        }
                        put("updatedAt", FieldValue.serverTimestamp())
                    }
                    runCatching { docRef.set(patch, SetOptions.merge()).await() }
                    Result.success(
                        existing.copy(
                            homeId = uid,
                            role = migratedRole,
                            isActive = true,
                            firstName = existing.firstName.ifBlank { nameParts.first },
                            lastName = existing.lastName.ifBlank { nameParts.second },
                        )
                    )
                } else {
                    Result.success(existing)
                }
            } else {
                val nameParts = splitDisplayName(displayName)
                val payload = buildMap<String, Any> {
                    put("uid", uid)
                    put("firstName", nameParts.first.take(60))
                    put("lastName", nameParts.second.take(60))
                    put("email", normalizedEmail)
                    put("phoneNumber", "")
                    put("homeId", uid)
                    put("role", UserProfile.ROLE_OWNER)
                    put("isActive", true)
                    if (!displayName.isNullOrBlank()) put("displayName", displayName.take(100))
                    put("phoneVerified", false)
                    put("createdAt", FieldValue.serverTimestamp())
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                docRef.set(payload).await()
                Result.success(
                    UserProfile(
                        id = uid,
                        uid = uid,
                        firstName = nameParts.first,
                        lastName = nameParts.second,
                        email = normalizedEmail,
                        phoneNumber = "",
                        homeId = uid,
                        role = UserProfile.ROLE_OWNER,
                        isActive = true,
                        displayName = displayName,
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    /**
     * Automatically backfills `homeId = ownerUid` on any legacy rooms, devices, and endpoints
     * owned by [ownerUid] that were created before shared-home `homeId` scoping was introduced.
     */
    suspend fun backfillOwnerHomeIdIfNeeded(ownerUid: String): Result<Int> {
        if (ownerUid.isBlank()) return Result.success(0)
        return try {
            val collections = listOf(COLLECTION_ROOMS, COLLECTION_DEVICES, COLLECTION_ENDPOINTS)
            var patchedCount = 0
            val batch = db.batch()

            for (collection in collections) {
                val snap = db.collection(collection)
                    .whereEqualTo("userId", ownerUid)
                    .get()
                    .await()
                for (doc in snap.documents) {
                    val currentHomeId = doc.getString("homeId").orEmpty()
                    if (currentHomeId.isBlank()) {
                        batch.update(
                            doc.reference,
                            mapOf(
                                "homeId" to ownerUid,
                                "updatedAt" to FieldValue.serverTimestamp(),
                            ),
                        )
                        patchedCount++
                    }
                }
            }

            if (patchedCount > 0) {
                batch.commit().await()
            }
            Result.success(patchedCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "backfill_homeId/$ownerUid")
            Result.failure(e)
        }
    }

    private fun splitDisplayName(displayName: String?): Pair<String, String> {
        val parts = displayName.orEmpty().trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        return when {
            parts.isEmpty() -> "" to ""
            parts.size == 1 -> parts[0] to ""
            else -> parts.first() to parts.drop(1).joinToString(" ")
        }
    }

    suspend fun updatePhoneVerification(
        uid: String,
        phoneNumber: String,
        verified: Boolean,
    ): Result<Unit> {
        val docRef = db.collection(COLLECTION_USERS).document(uid)
        return try {
            docRef.update(
                mapOf(
                    "phoneNumber" to phoneNumber.take(30),
                    "phoneVerified" to verified,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    fun observeAllUsers(): Flow<List<UserProfile>> = flow {
        val uid = requireUserId()
        emitAll(
            db.collection(COLLECTION_USERS)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        UserProfile::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    rethrowIfFatalFirestoreError(error, OperationType.LIST, COLLECTION_USERS, uid)
                }
        )
    }

    suspend fun updateUserRole(targetUid: String, newRole: String): Result<Unit> {
        require(targetUid.isNotBlank()) { "Target UID must not be blank" }
        val docRef = db.collection(COLLECTION_USERS).document(targetUid)
        return try {
            docRef.update(
                mapOf(
                    "role" to newRole,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    // --- ROOMS COLLECTION ---

    fun observeHomeRooms(homeId: String): Flow<List<Room>> = flow {
        val uid = requireUserId()
        val resolvedHomeId = homeId.ifBlank { uid }
        emitAll(
            db.collection(COLLECTION_ROOMS)
                .whereEqualTo("homeId", resolvedHomeId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        Room::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    rethrowIfFatalFirestoreError(error, OperationType.LIST, COLLECTION_ROOMS, uid)
                }
        )
    }

    fun observeUserRooms(userId: String): Flow<List<Room>> = observeHomeRooms(userId)

    suspend fun createRoom(name: String, icon: String, homeId: String = ""): Result<String> {
        val uid = requireUserId()
        val resolvedHomeId = homeId.ifBlank { uid }
        val docRef = db.collection(COLLECTION_ROOMS).document()
        val payload = mapOf(
            "name" to name.trim().take(60),
            "icon" to icon.trim().take(40),
            "userId" to uid,
            "homeId" to resolvedHomeId,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp(),
        )
        return try {
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun updateRoom(roomId: String, name: String, icon: String): Result<Unit> {
        val docRef = db.collection(COLLECTION_ROOMS).document(roomId)
        return try {
            docRef.update(
                mapOf(
                    "name" to name.trim().take(60),
                    "icon" to icon.trim().take(40),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteRoom(roomId: String): Result<Unit> {
        val docRef = db.collection(COLLECTION_ROOMS).document(roomId)
        return try {
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }

    // --- DEVICES (NODES) COLLECTION ---

    fun observeHomeDevicesWithMetadata(homeId: String): Flow<DevicesSnapshot> = flow {
        val uid = requireUserId()
        val resolvedHomeId = homeId.ifBlank { uid }
        emitAll(
            db.collection(COLLECTION_DEVICES)
                .whereEqualTo("homeId", resolvedHomeId)
                .snapshots(MetadataChanges.INCLUDE)
                .map { snapshot ->
                    DevicesSnapshot(
                        devices = snapshot.toObjects(
                            Device::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        ),
                        isFromCache = snapshot.metadata.isFromCache,
                    )
                }
                .catch { error ->
                    rethrowIfFatalFirestoreError(error, OperationType.LIST, COLLECTION_DEVICES, uid)
                }
        )
    }

    fun observeUserDevicesWithMetadata(userId: String): Flow<DevicesSnapshot> =
        observeHomeDevicesWithMetadata(userId)

    fun observeUserDevices(userId: String): Flow<List<Device>> =
        observeHomeDevicesWithMetadata(userId).map { it.devices }

    fun observeUnassignedDevices(): Flow<List<Device>> = flow {
        val uid = requireUserId()
        emitAll(
            db.collection(COLLECTION_DEVICES)
                .whereEqualTo("userId", Device.UNASSIGNED)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        Device::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    rethrowIfFatalFirestoreError(error, OperationType.LIST, COLLECTION_DEVICES, uid)
                }
        )
    }

    suspend fun createDevice(
        roomId: String,
        name: String,
        macAddress: String,
        localIp: String? = null,
        boardType: String = Device.BOARD_ESP8266,
        status: String = Device.STATUS_ONLINE,
        firmwareVersion: String? = "v2.4.1-nodemcu",
        homeId: String = "",
    ): Result<String> {
        val uid = requireUserId()
        val resolvedHomeId = homeId.ifBlank { uid }
        val docRef = db.collection(COLLECTION_DEVICES).document()
        val payload = buildMap<String, Any> {
            put("roomId", roomId)
            put("userId", uid)
            put("homeId", resolvedHomeId)
            put("name", name.trim().take(80))
            put("macAddress", macAddress.trim().uppercase().take(32))
            if (!localIp.isNullOrBlank()) put("localIp", localIp.trim().take(45))
            put("boardType", if (boardType.equals(Device.BOARD_ESP32, ignoreCase = true)) Device.BOARD_ESP32 else Device.BOARD_ESP8266)
            put("status", status)
            if (!firmwareVersion.isNullOrBlank()) put("firmwareVersion", firmwareVersion.take(32))
            put("createdAt", FieldValue.serverTimestamp())
            put("updatedAt", FieldValue.serverTimestamp())
        }
        return try {
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun getDeviceById(deviceId: String): Result<Device?> {
        val docRef = db.collection(COLLECTION_DEVICES).document(deviceId)
        return try {
            val snap = docRef.get().await()
            Result.success(
                snap.toObject(Device::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun updateDevice(
        deviceId: String,
        roomId: String,
        name: String,
        macAddress: String,
        localIp: String?,
        status: String,
        boardType: String? = null,
    ): Result<Unit> {
        val docRef = db.collection(COLLECTION_DEVICES).document(deviceId)
        val payload = buildMap<String, Any> {
            put("roomId", roomId)
            put("name", name.trim().take(80))
            put("macAddress", macAddress.trim().uppercase().take(32))
            if (!localIp.isNullOrBlank()) put("localIp", localIp.trim().take(45))
            if (!boardType.isNullOrBlank()) {
                put("boardType", if (boardType.equals(Device.BOARD_ESP32, ignoreCase = true)) Device.BOARD_ESP32 else Device.BOARD_ESP8266)
            }
            put("status", status)
            put("updatedAt", FieldValue.serverTimestamp())
        }
        return try {
            docRef.update(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun assignUnassignedDevice(
        deviceId: String,
        targetUserId: String,
        targetRoomId: String,
    ): Result<Unit> {
        val docRef = db.collection(COLLECTION_DEVICES).document(deviceId)
        return try {
            docRef.update(
                mapOf(
                    "userId" to targetUserId,
                    "homeId" to targetUserId,
                    "roomId" to targetRoomId,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteDevice(deviceId: String): Result<Unit> {
        val docRef = db.collection(COLLECTION_DEVICES).document(deviceId)
        return try {
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }

    // --- ENDPOINTS (5V RELAYS & ANALOG A0 SENSORS) COLLECTION ---

    fun observeHomeEndpoints(homeId: String): Flow<List<Endpoint>> = flow {
        val uid = requireUserId()
        val resolvedHomeId = homeId.ifBlank { uid }
        emitAll(
            db.collection(COLLECTION_ENDPOINTS)
                .whereEqualTo("homeId", resolvedHomeId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        Endpoint::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    rethrowIfFatalFirestoreError(error, OperationType.LIST, COLLECTION_ENDPOINTS, uid)
                }
        )
    }

    fun observeUserEndpoints(userId: String): Flow<List<Endpoint>> = observeHomeEndpoints(userId)

    suspend fun createEndpoint(
        deviceId: String,
        name: String,
        type: String,
        pin: String,
        relayState: Boolean = false,
        analogValue: Long = 0L,
        unit: String? = null,
        homeId: String = "",
        isEsp32: Boolean = false,
    ): Result<String> {
        val uid = requireUserId()
        val resolvedHomeId = homeId.ifBlank { uid }
        val canonicalPin = FirmwareGenerator.normalizeCanonicalPin(pin, isEsp32).take(12)
        val docRef = db.collection(COLLECTION_ENDPOINTS).document()
        val payload = buildMap<String, Any> {
            put("deviceId", deviceId)
            put("userId", uid)
            put("homeId", resolvedHomeId)
            put("name", name.trim().take(80))
            put("type", type)
            put("pin", canonicalPin)
            put("relayState", relayState)
            put("analogValue", analogValue.coerceIn(0L, 4095L))
            if (!unit.isNullOrBlank()) put("unit", unit.trim().take(16))
            put("createdAt", FieldValue.serverTimestamp())
            put("updatedAt", FieldValue.serverTimestamp())
        }
        return try {
            val batch = db.batch()
            batch.set(docRef, payload)
            if (type == Endpoint.TYPE_RELAY && deviceId.isNotBlank() && canonicalPin.isNotBlank()) {
                val deviceRef = db.collection(COLLECTION_DEVICES).document(deviceId)
                batch.update(
                    deviceRef,
                    mapOf(
                        "relays.$canonicalPin" to relayState,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                )
            }
            batch.commit().await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    /**
     * Atomically updates BOTH `endpoints/{endpointId}` (`relayState`) AND `devices/{deviceId}`
     * (`relays.{canonicalPin}`) in a single Firestore `WriteBatch` so the Android app UI and
     * the ESP32/ESP8266 `pollDevices()` REST GET stay 100% synchronized.
     */
    suspend fun toggleRelay(
        endpointId: String,
        newState: Boolean,
        deviceId: String? = null,
        pin: String? = null,
        isEsp32: Boolean = false,
    ): Result<Unit> {
        val epRef = db.collection(COLLECTION_ENDPOINTS).document(endpointId)
        val canonicalPin = pin?.let { FirmwareGenerator.normalizeCanonicalPin(it, isEsp32) }.orEmpty()
        return try {
            val batch = db.batch()
            batch.update(
                epRef,
                mapOf(
                    "relayState" to newState,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            if (!deviceId.isNullOrBlank() && canonicalPin.isNotBlank()) {
                val deviceRef = db.collection(COLLECTION_DEVICES).document(deviceId)
                batch.update(
                    deviceRef,
                    mapOf(
                        "relays.$canonicalPin" to newState,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                )
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, epRef.path)
            Result.failure(e)
        }
    }

    suspend fun updateAnalogSensor(
        endpointId: String,
        analogValue: Long,
        unit: String? = null,
    ): Result<Unit> {
        val docRef = db.collection(COLLECTION_ENDPOINTS).document(endpointId)
        val payload = buildMap<String, Any> {
            put("analogValue", analogValue.coerceIn(0L, 4095L))
            if (!unit.isNullOrBlank()) put("unit", unit.take(16))
            put("updatedAt", FieldValue.serverTimestamp())
        }
        return try {
            docRef.update(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun updateEndpoint(
        endpointId: String,
        name: String,
        pin: String,
        unit: String? = null,
        deviceId: String? = null,
        relayState: Boolean? = null,
        isEsp32: Boolean = false,
    ): Result<Unit> {
        val docRef = db.collection(COLLECTION_ENDPOINTS).document(endpointId)
        val canonicalPin = FirmwareGenerator.normalizeCanonicalPin(pin, isEsp32).take(12)
        val payload = buildMap<String, Any> {
            put("name", name.trim().take(80))
            put("pin", canonicalPin)
            if (!unit.isNullOrBlank()) put("unit", unit.trim().take(16))
            put("updatedAt", FieldValue.serverTimestamp())
        }
        return try {
            val batch = db.batch()
            batch.update(docRef, payload)
            if (!deviceId.isNullOrBlank() && relayState != null && canonicalPin != "A0") {
                val deviceRef = db.collection(COLLECTION_DEVICES).document(deviceId)
                batch.update(
                    deviceRef,
                    mapOf(
                        "relays.$canonicalPin" to relayState,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                )
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteEndpoint(endpointId: String): Result<Unit> {
        val docRef = db.collection(COLLECTION_ENDPOINTS).document(endpointId)
        return try {
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }

    // --- ADMIN NOTIFICATIONS COLLECTION ---

    fun observeAdminNotifications(): Flow<List<AdminNotification>> = flow {
        val uid = requireUserId()
        emitAll(
            db.collection(COLLECTION_ADMIN_NOTIFICATIONS)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        AdminNotification::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    rethrowIfFatalFirestoreError(
                        error,
                        OperationType.LIST,
                        COLLECTION_ADMIN_NOTIFICATIONS,
                        uid
                    )
                }
        )
    }

    suspend fun createAdminNotification(
        type: String,
        title: String,
        message: String,
        deviceId: String? = null,
    ): Result<String> {
        val uid = requireUserId()
        val email = auth.currentUser?.email
        val docRef = db.collection(COLLECTION_ADMIN_NOTIFICATIONS).document()
        val payload = buildMap<String, Any> {
            put("type", type)
            put("title", title.trim().take(100))
            put("message", message.trim().take(400))
            if (!deviceId.isNullOrBlank()) put("deviceId", deviceId)
            put("requesterUid", uid)
            if (!email.isNullOrBlank()) put("requesterEmail", email)
            put("resolved", false)
            put("createdAt", FieldValue.serverTimestamp())
            put("updatedAt", FieldValue.serverTimestamp())
        }
        return try {
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun resolveAdminNotification(notificationId: String, resolved: Boolean): Result<Unit> {
        val docRef = db.collection(COLLECTION_ADMIN_NOTIFICATIONS).document(notificationId)
        return try {
            docRef.update(
                mapOf(
                    "resolved" to resolved,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    private fun rethrowIfFatalFirestoreError(
        error: Throwable,
        operationType: OperationType,
        path: String,
        uid: String,
    ): Nothing {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(exceptionToLog, operationType, path)
        }
        throw error
    }

    companion object {
        const val COLLECTION_USERS = "users"
        const val COLLECTION_ROOMS = "rooms"
        const val COLLECTION_DEVICES = "devices"
        const val COLLECTION_ENDPOINTS = "endpoints"
        const val COLLECTION_ADMIN_NOTIFICATIONS = "admin_notifications"
    }
}
