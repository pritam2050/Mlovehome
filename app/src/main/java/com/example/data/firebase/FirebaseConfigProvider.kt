package com.example.data.firebase

import android.content.Context
import android.content.res.Resources
import com.example.R
import com.google.firebase.FirebaseApp

/**
 * Runtime snapshot of the active Firebase project connected to this Android app
 * (populated automatically by the com.google.gms.google-services plugin from app/google-services.json).
 */
data class ActiveFirebaseConfig(
    val apiKey: String,
    val projectId: String,
    val authDomain: String,
    val storageBucket: String,
    val messagingSenderId: String,
    val appId: String,
    val firestoreDatabaseId: String,
) {
    fun defaultFirestoreNodeUrl(nodeId: String): String {
        val cleanId = nodeId
            .replace("\"", "")
            .replace("\\", "")
            .replace("\n", " ")
            .replace("\r", " ")
            .trim()
            .ifBlank { "node_default" }
        return "https://firestore.googleapis.com/v1/projects/$projectId" +
            "/databases/$firestoreDatabaseId/documents/devices/$cleanId"
    }

    fun cloudFunctionsBaseUrl(region: String = "us-central1"): String {
        return "https://$region-$projectId.cloudfunctions.net/"
    }
}

sealed interface FirebaseConfigResult {
    data class Available(val config: ActiveFirebaseConfig) : FirebaseConfigResult
    data class Unavailable(val reason: String) : FirebaseConfigResult
}

/**
 * Dynamically extracts the active Firebase project configuration from FirebaseApp.getInstance().options
 * at runtime so switching app/google-services.json in Android Studio updates firmware generation,
 * AP/BLE provisioning payloads, and Cloud Functions endpoints automatically with zero hardcoded keys.
 */
object FirebaseConfigProvider {

    const val DEFAULT_FIRESTORE_DATABASE_ID = "(default)"

    /**
     * Reads the active Firebase configuration directly from [FirebaseApp.getInstance().options].
     * Throws [IllegalStateException] with an actionable message if Firebase is not initialized
     * or if required credentials (apiKey / projectId) are missing from google-services.json.
     */
    fun getActiveConfig(
        context: Context? = null,
        firestoreDatabaseIdOverride: String? = null,
    ): ActiveFirebaseConfig {
        val app = resolveFirebaseApp(context)
        val options = app.options

        val apiKey = options.apiKey.trim()
        if (apiKey.isBlank()) {
            error(
                "Firebase apiKey is missing in app/google-services.json. " +
                    "Connect Firebase in Android Studio (Tools -> Firebase) and rebuild."
            )
        }

        val projectId = options.projectId?.trim().orEmpty()
        if (projectId.isBlank()) {
            error(
                "Firebase projectId missing in google-services.json. " +
                    "Connect Firebase in Android Studio (Tools -> Firebase) and rebuild."
            )
        }

        val authDomain = "$projectId.firebaseapp.com"
        val storageBucket = options.storageBucket.orEmpty().trim()
        val messagingSenderId = options.gcmSenderId.orEmpty().trim()
        val appId = options.applicationId.trim()
        val firestoreDatabaseId = resolveFirestoreDatabaseId(
            context = context ?: runCatching { app.applicationContext }.getOrNull(),
            overrideId = firestoreDatabaseIdOverride,
        )

        return ActiveFirebaseConfig(
            apiKey = apiKey,
            projectId = projectId,
            authDomain = authDomain,
            storageBucket = storageBucket,
            messagingSenderId = messagingSenderId,
            appId = appId,
            firestoreDatabaseId = firestoreDatabaseId,
        )
    }

    /**
     * Non-throwing wrapper for Compose UI and ViewModels.
     */
    fun resolveConfig(
        context: Context? = null,
        firestoreDatabaseIdOverride: String? = null,
    ): FirebaseConfigResult {
        return try {
            FirebaseConfigResult.Available(
                getActiveConfig(
                    context = context,
                    firestoreDatabaseIdOverride = firestoreDatabaseIdOverride,
                )
            )
        } catch (t: Throwable) {
            FirebaseConfigResult.Unavailable(
                t.message ?: "Firebase is not initialized. Connect Firebase in Android Studio (Tools -> Firebase)."
            )
        }
    }

    private fun resolveFirebaseApp(context: Context?): FirebaseApp {
        return try {
            FirebaseApp.getInstance()
        } catch (notInit: Throwable) {
            val initialized = context?.applicationContext?.let { appCtx ->
                runCatching { FirebaseApp.initializeApp(appCtx) }.getOrNull()
            }
            initialized ?: throw IllegalStateException(
                "FirebaseApp is not initialized. Connect Firebase in Android Studio (Tools -> Firebase) " +
                    "and ensure app/google-services.json is configured.",
                notInit,
            )
        }
    }

    private fun resolveFirestoreDatabaseId(
        context: Context?,
        overrideId: String?,
    ): String {
        val explicit = overrideId?.trim().orEmpty()
        if (explicit.isNotEmpty()) return explicit

        if (context != null) {
            val configured = try {
                context.getString(R.string.firestore_database_id).trim()
            } catch (_: Resources.NotFoundException) {
                ""
            } catch (_: Exception) {
                ""
            }
            if (configured.isNotEmpty()) {
                return configured
            }
        }
        return DEFAULT_FIRESTORE_DATABASE_ID
    }
}
