package com.example.data.firebase

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

/**
 * Provisions new Firebase Auth users (such as Family Members) using a named secondary
 * [FirebaseApp] instance cloned dynamically from `FirebaseApp.getInstance().options`.
 *
 * CRITICAL GUARDRAIL:
 * Calling `FirebaseAuth.getInstance().createUserWithEmailAndPassword(...)` on the default app
 * signs out the currently logged-in Home Owner. Running creation on a dedicated secondary
 * [FirebaseApp] (`"FamilyProvisionerApp"`) keeps the primary Home Owner's session untouched,
 * signs out the secondary auth instance immediately, and executes Firestore writes on the
 * primary authenticated Firestore instance.
 */
class SecondaryAuthHelper(context: Context) {

    private val appContext: Context = context.applicationContext

    private fun getOrCreateSecondaryApp(): FirebaseApp {
        synchronized(LOCK) {
            FirebaseApp.getApps(appContext)
                .firstOrNull { it.name == SECONDARY_APP_NAME }
                ?.let { return it }

            val primaryOptions = FirebaseApp.getInstance().options
            return FirebaseApp.initializeApp(appContext, primaryOptions, SECONDARY_APP_NAME)
        }
    }

    /**
     * Creates a Firebase Auth email/password account on `"FamilyProvisionerApp"`, verifies the
     * primary Home Owner is still signed in via real Firebase Auth, invokes [onAuthAccountCreated]
     * (which writes `users/{newMemberUid}` + `phone_lookup/{normalizedPhone}` using the primary
     * Firestore instance), rolls back the new Auth user if Firestore fails, and ALWAYS signs out
     * the secondary Auth instance immediately.
     */
    suspend fun createMemberAuthAccount(
        email: String,
        password: String,
        onAuthAccountCreated: suspend (newMemberUid: String) -> Unit,
    ): Result<String> {
        val primaryUser = FirebaseAuth.getInstance().currentUser
        if (primaryUser == null) {
            return Result.failure(
                IllegalStateException(
                    "Home Owner is not signed in with Firebase Auth. Sign in with a real account (not local bypass) before adding family members."
                )
            )
        }

        val secondaryAuth = try {
            FirebaseAuth.getInstance(getOrCreateSecondaryApp())
        } catch (e: Exception) {
            Log.e(TAG, "Unable to initialize secondary FirebaseApp", e)
            return Result.failure(
                IllegalStateException(
                    "Firebase is not initialized (${e.javaClass.simpleName}: ${e.localizedMessage}).",
                    e,
                )
            )
        }

        // Ensure secondary app starts clean with no leftover session
        runCatching { secondaryAuth.signOut() }

        return try {
            val authResult = secondaryAuth
                .createUserWithEmailAndPassword(email, password)
                .await()
            val newUser = authResult.user
                ?: return Result.failure(IllegalStateException("Auth account created without a user record."))
            val newUid = newUser.uid

            try {
                onAuthAccountCreated(newUid)
                // Sign out secondary session immediately after successful provisioning
                runCatching { secondaryAuth.signOut() }
                Result.success(newUid)
            } catch (e: CancellationException) {
                runCatching { newUser.delete().await() }
                runCatching { secondaryAuth.signOut() }
                throw e
            } catch (batchError: Exception) {
                Log.e(TAG, "Firestore provisioning failed after Auth creation; rolling back Auth user", batchError)
                val rolledBack = runCatching { newUser.delete().await() }.isSuccess
                runCatching { secondaryAuth.signOut() }
                val detail = formatDetailedError(batchError)
                val message = if (rolledBack) {
                    "Firestore write failed ($detail). The temporary Auth user was rolled back cleanly."
                } else {
                    "Auth account was created for $email, but Firestore write failed ($detail). Remove or retry in Firebase Auth Console."
                }
                Result.failure(IllegalStateException(message, batchError))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Secondary Auth user creation failed: ${formatDetailedError(e)}", e)
            Result.failure(e)
        } finally {
            runCatching { secondaryAuth.signOut() }
                .onFailure { Log.w(TAG, "Secondary Auth signOut warning: ${it.message}") }
        }
    }

    private fun formatDetailedError(error: Throwable): String {
        val root = generateSequence(error) { it.cause }.lastOrNull() ?: error
        return when (root) {
            is FirebaseFirestoreException -> "[Firestore ${root.code.name}] ${root.message}"
            is FirebaseAuthException -> "[Auth ${root.errorCode}] ${root.message}"
            else -> "[${root.javaClass.simpleName}] ${root.localizedMessage ?: "Unknown error"}"
        }
    }

    companion object {
        private const val TAG = "SecondaryAuthHelper"
        const val SECONDARY_APP_NAME = "FamilyProvisionerApp"
        private val LOCK = Any()
    }
}
