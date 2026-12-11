package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.PropertyName
import com.google.firebase.firestore.ServerTimestamp
import java.util.Locale

/**
 * Strongly typed RBAC roles for MyLoveHome.
 * Backwards-compatible with legacy `"user"` (mapped to [OWNER]) and `"admin"` (mapped to [ADMIN]).
 */
enum class UserRole(val value: String, val displayLabel: String) {
    OWNER("OWNER", "Home Owner"),
    FAMILY_MEMBER("FAMILY_MEMBER", "Family Member"),
    ADMIN("ADMIN", "Administrator");

    companion object {
        fun fromString(raw: String?): UserRole {
            return when (raw?.trim()?.uppercase(Locale.US)) {
                "ADMIN" -> ADMIN
                "FAMILY_MEMBER" -> FAMILY_MEMBER
                "OWNER", "USER", null, "" -> OWNER
                else -> OWNER
            }
        }
    }
}

/**
 * Firestore document stored at `users/{uid}`.
 *
 * Uses explicit `@get:PropertyName("isActive")` / `@PropertyName("isActive")` so Firestore
 * serializes and deserializes the exact `"isActive"` field name in Kotlin.
 */
@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val uid: String = "",
    val firstName: String = "",
    val lastName: String = "",
    val email: String = "",
    val phoneNumber: String = "",
    val homeId: String = "",
    val role: String = UserRole.OWNER.value,
    @get:PropertyName("isActive")
    @PropertyName("isActive")
    val isActive: Boolean = true,
    val addedBy: String? = null,
    val displayName: String? = null,
    val phoneVerified: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val userRole: UserRole
        get() = UserRole.fromString(role)

    val isAdmin: Boolean
        get() = userRole == UserRole.ADMIN

    val isOwner: Boolean
        get() = userRole == UserRole.OWNER

    val isFamilyMember: Boolean
        get() = userRole == UserRole.FAMILY_MEMBER

    val canManageFamily: Boolean
        get() = isOwner || isAdmin

    val fullName: String
        get() {
            val combined = listOf(firstName.trim(), lastName.trim())
                .filter { it.isNotEmpty() }
                .joinToString(" ")
            return when {
                combined.isNotEmpty() -> combined
                !displayName.isNullOrBlank() -> displayName.trim()
                email.isNotBlank() -> email.substringBefore("@")
                else -> "Smart Home Member"
            }
        }

    /**
     * Resolves the shared `homeId` for querying rooms, devices, and endpoints.
     * Existing owners whose profile predates `homeId` seamlessly fall back to their own `uid`.
     */
    fun effectiveHomeId(fallbackUid: String = uid): String {
        if (homeId.isNotBlank()) return homeId.trim()
        return if (isFamilyMember) "" else fallbackUid.trim()
    }

    companion object {
        const val ROLE_OWNER = "OWNER"
        const val ROLE_FAMILY_MEMBER = "FAMILY_MEMBER"
        const val ROLE_ADMIN = "ADMIN"
        // Legacy aliases preserved for backwards compatibility with older documents
        const val ROLE_USER = "user"
    }
}

/**
 * Firestore document stored at `phone_lookup/{normalizedPhone}`.
 * Maps an E.164 phone number strictly to its Firebase Auth email & UID for unified login.
 */
@Keep
@IgnoreExtraProperties
data class PhoneLookup(
    @DocumentId val phoneNumber: String = "",
    val email: String = "",
    val uid: String = "",
)

/**
 * Validation & normalization helpers for Email, E.164 Phone Numbers, and Passwords.
 */
object PhoneNumberUtils {

    const val DEFAULT_COUNTRY_CODE = "+91"

    private val E164_REGEX = Regex("^\\+[1-9]\\d{7,14}$")
    private val EMAIL_REGEX = Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")

    val supportedCountryCodes: List<Pair<String, String>> = listOf(
        "+91" to "IN (+91)",
        "+1" to "US (+1)",
        "+44" to "UK (+44)",
        "+971" to "UAE (+971)",
        "+61" to "AU (+61)",
        "+65" to "SG (+65)",
    )

    fun isEmailInput(raw: String): Boolean = raw.trim().contains("@")

    fun normalizeEmail(raw: String): String = raw.trim().lowercase(Locale.US)

    fun isValidEmail(raw: String): Boolean = EMAIL_REGEX.matches(normalizeEmail(raw))

    /**
     * Normalizes a user-entered mobile number into strict E.164 format (e.g. `+919876543210`).
     * - Strips spaces, dashes, parentheses, and dots.
     * - Converts leading `00` international dialing prefix to `+`.
     * - Prepends [defaultCountryCode] when a 10-digit local number (or 11-digit `0`-prefixed
     *   local number) is entered without a country code.
     * - Returns `null` if the resulting number is not valid E.164 (`+` followed by 8–15 digits).
     */
    fun normalize(raw: String, defaultCountryCode: String = DEFAULT_COUNTRY_CODE): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null

        val cleaned = buildString(trimmed.length) {
            trimmed.forEachIndexed { index, ch ->
                when {
                    ch.isDigit() -> append(ch)
                    ch == '+' && index == 0 -> append(ch)
                }
            }
        }
        if (cleaned.isEmpty()) return null

        val cleanCode = defaultCountryCode.trim().let { code ->
            val digits = code.filter { it.isDigit() }
            if (digits.isNotEmpty()) "+$digits" else DEFAULT_COUNTRY_CODE
        }

        val candidate = when {
            cleaned.startsWith("+") -> cleaned
            cleaned.startsWith("00") && cleaned.length > 2 -> "+${cleaned.substring(2)}"
            cleaned.length == 10 -> "$cleanCode$cleaned"
            cleaned.length == 11 && cleaned.startsWith("0") -> "$cleanCode${cleaned.substring(1)}"
            cleaned.length in 11..15 -> "+$cleaned"
            else -> return null
        }

        return candidate.takeIf { E164_REGEX.matches(it) }
    }

    /**
     * Validates password strength: minimum 8 characters, at least one letter and one digit.
     * Returns `null` if valid, or a user-facing validation error message.
     */
    fun validatePassword(password: String): String? {
        if (password.length < 8) {
            return "Password must be at least 8 characters long."
        }
        if (!password.any { it.isLetter() }) {
            return "Password must include at least one letter."
        }
        if (!password.any { it.isDigit() }) {
            return "Password must include at least one number."
        }
        return null
    }
}
