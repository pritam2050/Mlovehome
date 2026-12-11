package com.example.data.firebase

import android.content.Context
import android.util.Log
import com.example.R
import com.example.data.model.PhoneLookup
import com.example.data.model.PhoneNumberUtils
import com.example.data.model.UserProfile
import com.example.data.model.UserRole
import com.google.firebase.Firebase
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class AccountDisabledException(message: String) : IllegalStateException(message)

sealed interface SessionStatus {
    data object Loading : SessionStatus
    data class Active(val profile: UserProfile) : SessionStatus
    data class Revoked(val reason: String) : SessionStatus
}

/**
 * Coordinates unified Email OR Mobile Number + Password login, owner profile auto-heal,
 * `phone_lookup` indexing, live session revocation monitoring, Edit Profile atomic partial updates,
 * strictly decoupled re-authenticated password changes, and Home Owner Family Management.
 */
class AuthRepository(
    private val db: FirebaseFirestore,
    private val smartHomeRepository: SmartHomeRepository,
    private val secondaryAuthHelper: SecondaryAuthHelper? = null,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        db = FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        ),
        smartHomeRepository = SmartHomeRepository(context),
        secondaryAuthHelper = SecondaryAuthHelper(context),
    )

    /**
     * Auto-heals `users/{uid}` on login, session restore, or before privileged Owner actions.
     * If `users/{uid}` is missing or lacks `role` or `homeId` (common for pre-existing accounts),
     * backfills `role = "OWNER"`, `homeId = uid`, and `isActive = true` via `SetOptions.merge()`
     * so Firestore security rules checking `role == "OWNER"` / `homeId` never fail with PERMISSION_DENIED.
     */
    suspend fun ensureOwnerProfileHealed(
        uid: String,
        email: String,
        displayName: String? = null,
    ): Result<UserProfile> {
        val docRef = db.collection(SmartHomeRepository.COLLECTION_USERS).document(uid)
        val normalizedEmail = PhoneNumberUtils.normalizeEmail(email)
        return try {
            val snap = docRef.get().await()
            if (!snap.exists()) {
                val parts = splitDisplayName(displayName)
                val payload = buildMap<String, Any> {
                    put("uid", uid)
                    put("firstName", parts.first.take(60))
                    put("lastName", parts.second.take(60))
                    put("email", normalizedEmail)
                    put("phoneNumber", "")
                    put("homeId", uid)
                    put("role", UserRole.OWNER.value)
                    put("isActive", true)
                    put("addedBy", "")
                    if (!displayName.isNullOrBlank()) put("displayName", displayName.take(100))
                    put("phoneVerified", false)
                    put("createdAt", FieldValue.serverTimestamp())
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                docRef.set(payload, SetOptions.merge()).await()
                return Result.success(
                    UserProfile(
                        id = uid,
                        uid = uid,
                        firstName = parts.first,
                        lastName = parts.second,
                        email = normalizedEmail,
                        phoneNumber = "",
                        homeId = uid,
                        role = UserRole.OWNER.value,
                        isActive = true,
                        addedBy = "",
                        displayName = displayName,
                    )
                )
            }

            val existing = snap.toObject(
                UserProfile::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
            ) ?: UserProfile(id = uid, uid = uid, email = normalizedEmail, homeId = uid)

            val rawRole = snap.getString("role").orEmpty()
            val rawHomeId = snap.getString("homeId").orEmpty()
            val hasIsActive = snap.contains("isActive")
            val isFamilyMember = rawRole.equals(UserRole.FAMILY_MEMBER.value, ignoreCase = true)

            if (!isFamilyMember && (rawRole.isBlank() || rawRole == UserProfile.ROLE_USER || rawHomeId.isBlank() || !hasIsActive)) {
                val parts = splitDisplayName(existing.displayName ?: displayName)
                val targetRole = if (rawRole.equals(UserRole.ADMIN.value, ignoreCase = true)) {
                    UserRole.ADMIN.value
                } else {
                    UserRole.OWNER.value
                }
                val healPayload = buildMap<String, Any> {
                    put("uid", uid)
                    if (snap.getString("email").isNullOrBlank()) put("email", normalizedEmail)
                    put("role", targetRole)
                    put("homeId", uid)
                    put("isActive", true)
                    if (!snap.contains("addedBy")) put("addedBy", "")
                    if (existing.firstName.isBlank() && parts.first.isNotBlank()) {
                        put("firstName", parts.first.take(60))
                    }
                    if (existing.lastName.isBlank() && parts.second.isNotBlank()) {
                        put("lastName", parts.second.take(60))
                    }
                    if (!snap.contains("createdAt")) put("createdAt", FieldValue.serverTimestamp())
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                docRef.set(healPayload, SetOptions.merge()).await()
                return Result.success(
                    existing.copy(
                        uid = uid,
                        email = existing.email.ifBlank { normalizedEmail },
                        role = targetRole,
                        homeId = uid,
                        isActive = true,
                        firstName = existing.firstName.ifBlank { parts.first },
                        lastName = existing.lastName.ifBlank { parts.second },
                    )
                )
            }

            Result.success(existing)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    /**
     * Unified login supporting either an Email address or a Mobile Number + Password.
     */
    suspend fun signInWithIdentifierAndPassword(
        identifier: String,
        password: String,
        defaultCountryCode: String = PhoneNumberUtils.DEFAULT_COUNTRY_CODE,
    ): Result<UserProfile> {
        val rawInput = identifier.trim()
        if (rawInput.isBlank()) {
            return Result.failure(IllegalArgumentException("Enter your email address or mobile number."))
        }
        if (password.isBlank()) {
            return Result.failure(IllegalArgumentException("Enter your password."))
        }

        val resolvedEmail: String = if (PhoneNumberUtils.isEmailInput(rawInput)) {
            if (!PhoneNumberUtils.isValidEmail(rawInput)) {
                return Result.failure(IllegalArgumentException("Enter a valid email address."))
            }
            PhoneNumberUtils.normalizeEmail(rawInput)
        } else {
            val normalizedPhone = PhoneNumberUtils.normalize(rawInput, defaultCountryCode)
                ?: return Result.failure(
                    IllegalArgumentException("Enter a valid 10-digit mobile number or E.164 number (e.g. +919876543210).")
                )
            val lookupResult = lookupEmailByPhone(normalizedPhone)
            lookupResult.getOrElse { return Result.failure(it) }
        }

        return try {
            val authResult = auth.signInWithEmailAndPassword(resolvedEmail, password).await()
            val firebaseUser = authResult.user
                ?: return Result.failure(IllegalStateException("Authentication succeeded without a user session."))

            val profile = ensureOwnerProfileHealed(
                uid = firebaseUser.uid,
                email = firebaseUser.email ?: resolvedEmail,
                displayName = firebaseUser.displayName,
            ).getOrElse { error ->
                auth.signOut()
                return Result.failure(error)
            }

            if (!profile.isActive || (profile.isFamilyMember && profile.homeId.isBlank())) {
                auth.signOut()
                return Result.failure(AccountDisabledException(REVOKED_MESSAGE))
            }

            if (profile.canManageFamily) {
                smartHomeRepository.backfillOwnerHomeIdIfNeeded(firebaseUser.uid)
            }

            Result.success(profile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Unified sign-in failed: ${e.message}", e)
            Result.failure(IllegalStateException(mapAuthErrorMessage(e), e))
        }
    }

    /**
     * Single-document exact read of `phone_lookup/{normalizedPhone}` for login resolution.
     */
    suspend fun lookupEmailByPhone(normalizedPhone: String): Result<String> {
        val docRef = db.collection(COLLECTION_PHONE_LOOKUP).document(normalizedPhone)
        return try {
            val snap = docRef.get().await()
            if (!snap.exists()) {
                return Result.failure(
                    IllegalArgumentException("No account is registered with mobile number $normalizedPhone.")
                )
            }
            val lookup = snap.toObject(PhoneLookup::class.java)
            val email = lookup?.email?.trim().orEmpty()
            if (email.isBlank()) {
                Result.failure(IllegalArgumentException("Phone lookup record is incomplete. Sign in with your email."))
            } else {
                Result.success(PhoneNumberUtils.normalizeEmail(email))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, docRef.path)
            Result.failure(IllegalStateException(mapAuthErrorMessage(e), e))
        }
    }

    /**
     * Real-time observer on `users/{uid}` used by the app root to instantly sign out
     * suspended or removed family members.
     */
    fun observeSessionStatus(uid: String): Flow<SessionStatus> = flow {
        if (uid.isBlank()) {
            emit(SessionStatus.Loading)
            return@flow
        }
        val docRef = db.collection(SmartHomeRepository.COLLECTION_USERS).document(uid)
        emitAll(
            docRef.snapshots()
                .map { snapshot ->
                    if (!snapshot.exists()) {
                        SessionStatus.Loading
                    } else {
                        val profile = snapshot.toObject(
                            UserProfile::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                        )
                        when {
                            profile == null -> SessionStatus.Loading
                            !profile.isActive || (profile.isFamilyMember && profile.homeId.isBlank()) ->
                                SessionStatus.Revoked(REVOKED_MESSAGE)
                            else -> SessionStatus.Active(profile)
                        }
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    Log.w(TAG, "Session profile observer warning: ${error.message}")
                }
        )
    }

    /**
     * Atomically updates ONLY safe editable profile fields (`firstName`, `lastName`, `displayName`,
     * `phoneNumber`, `updatedAt`) via `.update(mapOf(...))` — NEVER overwriting restricted fields
     * (`role`, `homeId`, `isActive`) — while keeping `phone_lookup/{phone}` synchronized.
     */
    suspend fun updateUserProfile(
        currentProfile: UserProfile,
        firstName: String,
        lastName: String,
        phoneInput: String,
        defaultCountryCode: String = PhoneNumberUtils.DEFAULT_COUNTRY_CODE,
    ): Result<UserProfile> {
        val firebaseUser = auth.currentUser
            ?: return Result.failure(IllegalStateException("You must be signed in to update your profile."))
        val uid = firebaseUser.uid

        val cleanFirst = firstName.trim()
        val cleanLast = lastName.trim()
        if (cleanFirst.isBlank()) {
            return Result.failure(IllegalArgumentException("First name is required."))
        }
        if (cleanLast.isBlank()) {
            return Result.failure(IllegalArgumentException("Last name is required."))
        }

        val normalizedNewPhone = if (phoneInput.isBlank()) {
            ""
        } else {
            PhoneNumberUtils.normalize(phoneInput, defaultCountryCode)
                ?: return Result.failure(
                    IllegalArgumentException("Enter a valid mobile number (e.g. +919876543210).")
                )
        }

        val normalizedOldPhone = currentProfile.phoneNumber.trim()
        val normalizedEmail = PhoneNumberUtils.normalizeEmail(
            currentProfile.email.ifBlank { firebaseUser.email.orEmpty() }
        )

        return try {
            // Ensure profile doc exists & owner metadata is healed before partial .update()
            ensureOwnerProfileHealed(uid, normalizedEmail, firebaseUser.displayName).getOrThrow()

            // 1. Pre-check phone_lookup collision when phone number is added or changed
            if (normalizedNewPhone.isNotBlank() && normalizedNewPhone != normalizedOldPhone) {
                val existingSnap = db.collection(COLLECTION_PHONE_LOOKUP)
                    .document(normalizedNewPhone)
                    .get()
                    .await()
                if (existingSnap.exists()) {
                    val ownerUid = existingSnap.getString("uid").orEmpty()
                    if (ownerUid.isNotBlank() && ownerUid != uid) {
                        return Result.failure(
                            IllegalStateException("This mobile number is already registered to another account.")
                        )
                    }
                }
            }

            // 2. Atomic WriteBatch: delete old lookup, write new lookup (with required timestamps),
            //    and partial-update ONLY safe user fields via batch.update(...)
            val batch = db.batch()

            if (normalizedOldPhone.isNotBlank() && normalizedOldPhone != normalizedNewPhone) {
                val oldLookupRef = db.collection(COLLECTION_PHONE_LOOKUP).document(normalizedOldPhone)
                batch.delete(oldLookupRef)
            }

            if (normalizedNewPhone.isNotBlank()) {
                val newLookupRef = db.collection(COLLECTION_PHONE_LOOKUP).document(normalizedNewPhone)
                batch.set(
                    newLookupRef,
                    mapOf(
                        "email" to normalizedEmail,
                        "uid" to uid,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                )
            }

            val fullDisplayName = "$cleanFirst $cleanLast".trim()
            val userRef = db.collection(SmartHomeRepository.COLLECTION_USERS).document(uid)
            batch.update(
                userRef,
                mapOf(
                    "firstName" to cleanFirst.take(60),
                    "lastName" to cleanLast.take(60),
                    "displayName" to fullDisplayName.take(100),
                    "phoneNumber" to normalizedNewPhone.take(30),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )

            batch.commit().await()

            Result.success(
                currentProfile.copy(
                    firstName = cleanFirst,
                    lastName = cleanLast,
                    displayName = fullDisplayName,
                    phoneNumber = normalizedNewPhone,
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "users/$uid")
            Result.failure(IllegalStateException(mapAuthErrorMessage(e), e))
        }
    }

    /**
     * Securely changes the signed-in user's password in Firebase Auth ONLY — strictly decoupled
     * from Firestore writes so Firestore rules can never block a password change.
     */
    suspend fun changePassword(
        currentPassword: String,
        newPassword: String,
        confirmPassword: String,
    ): Result<Unit> {
        val firebaseUser = auth.currentUser
            ?: return Result.failure(IllegalStateException("You must be signed in to change your password."))
        val userEmail = firebaseUser.email?.trim().orEmpty()
        if (userEmail.isBlank()) {
            return Result.failure(IllegalStateException("Account email is unavailable for password verification."))
        }

        val hasPasswordProvider = firebaseUser.providerData.any {
            it.providerId == EmailAuthProvider.PROVIDER_ID
        }
        if (!hasPasswordProvider) {
            return Result.failure(
                IllegalStateException("This account uses Google Sign-In. Manage your password in Google Account settings.")
            )
        }

        if (currentPassword.isBlank()) {
            return Result.failure(IllegalArgumentException("Enter your current password."))
        }
        PhoneNumberUtils.validatePassword(newPassword)?.let { msg ->
            return Result.failure(IllegalArgumentException(msg))
        }
        if (newPassword != confirmPassword) {
            return Result.failure(IllegalArgumentException("New password and confirmation do not match."))
        }
        if (currentPassword == newPassword) {
            return Result.failure(IllegalArgumentException("New password must be different from your current password."))
        }

        return try {
            val credential = EmailAuthProvider.getCredential(userEmail, currentPassword)
            firebaseUser.reauthenticate(credential).await()
            firebaseUser.updatePassword(newPassword).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Password change failed: ${e.message}", e)
            Result.failure(IllegalStateException(mapAuthErrorMessage(e), e))
        }
    }

    // --- FOOLPROOF FAMILY MANAGEMENT (OWNER / ADMIN ONLY) ---

    fun observeFamilyMembers(ownerHomeId: String): Flow<List<UserProfile>> = flow {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("Sign in required to observe family members.")
        emitAll(
            db.collection(SmartHomeRepository.COLLECTION_USERS)
                .whereEqualTo("homeId", ownerHomeId)
                .whereEqualTo("role", UserRole.FAMILY_MEMBER.value)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        UserProfile::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    ).sortedBy { it.fullName.lowercase() }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val ex = firestoreError ?: (error as? Exception)
                    if (ex != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(ex, OperationType.LIST, SmartHomeRepository.COLLECTION_USERS)
                    }
                    throw error
                }
        )
    }

    /**
     * Adds a family member without logging out the Home Owner:
     * 1. Verifies real Firebase Auth session and auto-heals Owner's `users/{ownerUid}` doc first.
     * 2. Pre-validates fields and checks `phone_lookup/{normalizedPhone}` for collisions.
     * 3. Uses [SecondaryAuthHelper] (`"FamilyProvisionerApp"`) to create the Auth account.
     * 4. Uses the primary Owner's Firestore instance to atomically commit `users/{newUid}`
     *    and `phone_lookup/{normalizedPhone}` (including required `createdAt` server timestamp).
     */
    suspend fun addFamilyMember(
        ownerProfile: UserProfile,
        firstName: String,
        lastName: String,
        email: String,
        phoneInput: String,
        password: String,
        confirmPassword: String,
        defaultCountryCode: String = PhoneNumberUtils.DEFAULT_COUNTRY_CODE,
    ): Result<String> {
        val primaryUser = auth.currentUser
            ?: return Result.failure(
                IllegalStateException("Home Owner must be signed in with Firebase Auth to add family members.")
            )
        val ownerUid = primaryUser.uid
        if (!ownerProfile.canManageFamily) {
            return Result.failure(IllegalStateException("Only the Home Owner can add family members."))
        }
        val helper = secondaryAuthHelper
            ?: return Result.failure(IllegalStateException("SecondaryAuthHelper is not configured."))

        val cleanFirst = firstName.trim()
        val cleanLast = lastName.trim()
        val cleanEmail = PhoneNumberUtils.normalizeEmail(email)
        if (cleanFirst.isBlank() || cleanLast.isBlank()) {
            return Result.failure(IllegalArgumentException("First name and last name are required."))
        }
        if (!PhoneNumberUtils.isValidEmail(cleanEmail)) {
            return Result.failure(IllegalArgumentException("Enter a valid email address."))
        }
        val normalizedPhone = PhoneNumberUtils.normalize(phoneInput, defaultCountryCode)
            ?: return Result.failure(
                IllegalArgumentException("Enter a valid mobile number (e.g. +919876543210).")
            )
        PhoneNumberUtils.validatePassword(password)?.let { msg ->
            return Result.failure(IllegalArgumentException(msg))
        }
        if (password != confirmPassword) {
            return Result.failure(IllegalArgumentException("Password and confirm password do not match."))
        }

        // 1. Auto-heal Owner's profile doc before writing family member records so Firestore rules pass
        val healedOwner = ensureOwnerProfileHealed(
            uid = ownerUid,
            email = ownerProfile.email.ifBlank { primaryUser.email.orEmpty() },
            displayName = ownerProfile.displayName ?: primaryUser.displayName,
        ).getOrElse { err ->
            return Result.failure(IllegalStateException(mapAuthErrorMessage(err), err))
        }

        // 2. Pre-creation collision check on phone_lookup
        try {
            val existingLookup = db.collection(COLLECTION_PHONE_LOOKUP)
                .document(normalizedPhone)
                .get()
                .await()
            if (existingLookup.exists()) {
                return Result.failure(IllegalStateException("This phone number is already registered."))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, "$COLLECTION_PHONE_LOOKUP/$normalizedPhone")
            return Result.failure(IllegalStateException(mapAuthErrorMessage(e), e))
        }

        val targetHomeId = healedOwner.effectiveHomeId(ownerUid)

        // Ensure owner's own rooms/devices have homeId populated before member logs in
        smartHomeRepository.backfillOwnerHomeIdIfNeeded(ownerUid)

        return helper.createMemberAuthAccount(
            email = cleanEmail,
            password = password,
        ) { newMemberUid ->
            val batch = db.batch()
            val memberDocRef = db.collection(SmartHomeRepository.COLLECTION_USERS).document(newMemberUid)
            val phoneLookupRef = db.collection(COLLECTION_PHONE_LOOKUP).document(normalizedPhone)
            val fullName = "$cleanFirst $cleanLast".trim()

            batch.set(
                memberDocRef,
                mapOf(
                    "uid" to newMemberUid,
                    "firstName" to cleanFirst.take(60),
                    "lastName" to cleanLast.take(60),
                    "displayName" to fullName.take(100),
                    "email" to cleanEmail,
                    "phoneNumber" to normalizedPhone,
                    "homeId" to targetHomeId,
                    "role" to UserRole.FAMILY_MEMBER.value,
                    "isActive" to true,
                    "addedBy" to ownerUid,
                    "phoneVerified" to false,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )

            batch.set(
                phoneLookupRef,
                mapOf(
                    "email" to cleanEmail,
                    "uid" to newMemberUid,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )

            batch.commit().await()
        }.recoverCatching { err ->
            throw IllegalStateException(mapAuthErrorMessage(err), err)
        }
    }

    /**
     * Enables or suspends a family member in real time. Setting `isActive = false` immediately
     * triggers the live session guard on the member's device and blocks Firestore queries.
     */
    suspend fun setFamilyMemberActive(memberUid: String, active: Boolean): Result<Unit> {
        val docRef = db.collection(SmartHomeRepository.COLLECTION_USERS).document(memberUid)
        return try {
            docRef.update(
                mapOf(
                    "isActive" to active,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(IllegalStateException(mapAuthErrorMessage(e), e))
        }
    }

    /**
     * Permanently removes a family member from the home: sets `isActive = false`, clears
     * `homeId = ""` (revoking all room/device access immediately), and deletes `phone_lookup/{phone}`.
     */
    suspend fun removeFamilyMember(member: UserProfile): Result<Unit> {
        val memberUid = member.uid.ifBlank { member.id }
        if (memberUid.isBlank()) {
            return Result.failure(IllegalArgumentException("Invalid family member record."))
        }
        return try {
            val batch = db.batch()
            val memberRef = db.collection(SmartHomeRepository.COLLECTION_USERS).document(memberUid)
            batch.update(
                memberRef,
                mapOf(
                    "isActive" to false,
                    "homeId" to "",
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            val phone = member.phoneNumber.trim()
            if (phone.isNotBlank()) {
                batch.delete(db.collection(COLLECTION_PHONE_LOOKUP).document(phone))
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "users/$memberUid")
            Result.failure(IllegalStateException(mapAuthErrorMessage(e), e))
        }
    }

    /**
     * Maps Firebase Auth and Firestore exceptions into clear, diagnostic messages exposing exact
     * error codes (`FirebaseAuthException.errorCode` / `FirebaseFirestoreException.code`) so
     * permission or auth issues are never masked behind generic errors.
     */
    fun mapAuthErrorMessage(error: Throwable): String {
        val chain = generateSequence(error) { it.cause }.toList()
        val authEx = chain.filterIsInstance<FirebaseAuthException>().firstOrNull()
        val firestoreEx = chain.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
        return when {
            error is AccountDisabledException -> error.message ?: REVOKED_MESSAGE
            error is IllegalArgumentException -> error.message ?: "Please check your input."
            authEx is FirebaseAuthInvalidCredentialsException ->
                "Invalid credentials (${authEx.errorCode}): Check your email/mobile number and current password."
            authEx is FirebaseAuthInvalidUserException ->
                "Account not found (${authEx.errorCode}): Contact your Home Owner for access."
            authEx is FirebaseAuthUserCollisionException ->
                "Email already in use (${authEx.errorCode}): An account with this email already exists."
            authEx is FirebaseAuthWeakPasswordException ->
                "Weak password (${authEx.errorCode}): ${authEx.reason ?: "Use at least 8 characters with letters and numbers."}"
            authEx is FirebaseAuthRecentLoginRequiredException ->
                "Re-authentication required (${authEx.errorCode}): Sign out and sign back in before changing password."
            authEx != null ->
                "Firebase Auth error (${authEx.errorCode}): ${authEx.localizedMessage ?: "Authentication failed."}"
            firestoreEx != null ->
                "Firestore error (${firestoreEx.code.name}): ${firestoreEx.localizedMessage ?: "Database request rejected."}"
            chain.any { it is FirebaseTooManyRequestsException } ->
                "Too many attempts. Wait a moment and try again."
            chain.any { it is FirebaseNetworkException } ->
                "Network error. Check your internet connection and try again."
            else -> error.localizedMessage ?: "Operation failed (${error.javaClass.simpleName})."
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

    companion object {
        private const val TAG = "AuthRepository"
        const val COLLECTION_PHONE_LOOKUP = "phone_lookup"
        const val REVOKED_MESSAGE = "Your home access has been disabled by the Home Owner."
    }
}
