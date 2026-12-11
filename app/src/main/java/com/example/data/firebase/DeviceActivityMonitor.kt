package com.example.data.firebase

import com.example.data.model.Device
import com.google.firebase.Timestamp
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive

/**
 * Snapshot of a device's real-time Cloud Firestore presence evaluated strictly client-side
 * from server-backed snapshot metadata and the NodeMCU's `lastSeen` server timestamp.
 */
data class DeviceActivityState(
    val deviceId: String,
    val isOnline: Boolean,
    val relativeLastSeen: String,
    val lastSeenMs: Long?,
    val isFromCache: Boolean,
)

/**
 * Evaluates NodeMCU online/offline presence using the 20-second ESP32 heartbeat
 * and a 50-second staleness threshold (2.5x heartbeat interval) without writing
 * offline state back to Firestore.
 */
object DeviceActivityMonitor {

    const val HEARTBEAT_INTERVAL_MS: Long = 20_000L
    const val OFFLINE_TIMEOUT_MS: Long = 50_000L
    const val TICKER_INTERVAL_MS: Long = 5_000L

    /**
     * Real-time Wi-Fi + Firestore online check:
     * A node is ONLINE if and only if:
     *   1. `lastSeen != null` (written by Firestore server `REQUEST_TIME` on NodeMCU heartbeat), AND
     *   2. `(currentTimeMs - lastSeen.toDate().time) <= OFFLINE_TIMEOUT_MS`.
     *
     * Handles slight negative clock skew safely when the Firestore server clock is a few seconds
     * ahead of the Android device clock (`ageMs <= OFFLINE_TIMEOUT_MS` evaluates true), and does
     * not falsely mark a fresh server-stamped heartbeat OFFLINE during brief Firestore cache
     * hydration (`isFromCache` is still preserved on [DeviceActivityState] for UI diagnostics).
     */
    fun isNodeOnline(
        lastSeen: Timestamp?,
        isFromCache: Boolean = false,
        currentTimeMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (lastSeen == null) return false
        val ageMs = currentTimeMs - lastSeen.toDate().time
        return ageMs <= OFFLINE_TIMEOUT_MS
    }

    fun evaluateDevice(
        device: Device,
        isFromCache: Boolean,
        currentTimeMs: Long = System.currentTimeMillis(),
    ): DeviceActivityState {
        val online = isNodeOnline(
            lastSeen = device.lastSeen,
            isFromCache = isFromCache,
            currentTimeMs = currentTimeMs,
        )
        return DeviceActivityState(
            deviceId = device.deviceId,
            isOnline = online,
            relativeLastSeen = formatRelativeLastSeen(
                lastSeen = device.lastSeen,
                isOnline = online,
                currentTimeMs = currentTimeMs,
            ),
            lastSeenMs = device.lastSeen?.toDate()?.time,
            isFromCache = isFromCache,
        )
    }

    fun evaluateAll(
        devices: List<Device>,
        isFromCache: Boolean,
        currentTimeMs: Long = System.currentTimeMillis(),
    ): Map<String, DeviceActivityState> {
        return devices.associate { device ->
            device.deviceId to evaluateDevice(
                device = device,
                isFromCache = isFromCache,
                currentTimeMs = currentTimeMs,
            )
        }
    }

    /**
     * Formats human-readable relative activity text (e.g., "Active just now",
     * "Last seen 3m ago", or "Never connected").
     */
    fun formatRelativeLastSeen(
        lastSeen: Timestamp?,
        isOnline: Boolean,
        currentTimeMs: Long = System.currentTimeMillis(),
    ): String {
        if (lastSeen == null) return "Never connected"

        val diffMs = (currentTimeMs - lastSeen.toDate().time).coerceAtLeast(0L)
        if (isOnline && diffMs <= OFFLINE_TIMEOUT_MS) {
            return "Active just now"
        }

        val seconds = diffMs / 1_000L
        return when {
            seconds < 60L -> "Last seen ${seconds.coerceAtLeast(1L)}s ago"
            seconds < 3_600L -> "Last seen ${seconds / 60L}m ago"
            seconds < 86_400L -> "Last seen ${seconds / 3_600L}h ago"
            else -> "Last seen ${seconds / 86_400L}d ago"
        }
    }

    /**
     * Cold ticker Flow emitting [System.currentTimeMillis] immediately and every [intervalMs] ms.
     * Combine with Firestore snapshot Flows and share via `SharingStarted.WhileSubscribed(5000)`
     * so the ticker automatically pauses when the app enters the background.
     */
    fun tickerFlow(intervalMs: Long = TICKER_INTERVAL_MS): Flow<Long> = flow {
        while (currentCoroutineContext().isActive) {
            emit(System.currentTimeMillis())
            delay(intervalMs)
        }
    }
}
