package com.example.data.firebase

import com.example.data.model.Device
import com.google.firebase.Timestamp
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

class DeviceActivityMonitorTest {

    @Test
    fun isNodeOnline_evaluatesTimestampWithin50sAndHandlesClockSkewAndCacheSafely() {
        val nowMs = 1_750_000_000_000L
        val freshTimestamp = Timestamp(Date(nowMs - 20_000L))
        val slightServerAheadTimestamp = Timestamp(Date(nowMs + 3_000L))
        val boundaryTimestamp = Timestamp(Date(nowMs - DeviceActivityMonitor.OFFLINE_TIMEOUT_MS))
        val staleTimestamp = Timestamp(Date(nowMs - DeviceActivityMonitor.OFFLINE_TIMEOUT_MS - 1L))

        // Online when heartbeat is fresh, at 50s boundary, or server clock is slightly ahead
        assertTrue(DeviceActivityMonitor.isNodeOnline(freshTimestamp, isFromCache = false, currentTimeMs = nowMs))
        assertTrue(DeviceActivityMonitor.isNodeOnline(slightServerAheadTimestamp, isFromCache = false, currentTimeMs = nowMs))
        assertTrue(DeviceActivityMonitor.isNodeOnline(boundaryTimestamp, isFromCache = false, currentTimeMs = nowMs))

        // Does not falsely mark a fresh server-stamped heartbeat offline during brief cache hydration
        assertTrue(DeviceActivityMonitor.isNodeOnline(freshTimestamp, isFromCache = true, currentTimeMs = nowMs))

        // Offline if lastSeen is missing or older than 50s (even from cache)
        assertFalse(DeviceActivityMonitor.isNodeOnline(null, isFromCache = false, currentTimeMs = nowMs))
        assertFalse(DeviceActivityMonitor.isNodeOnline(staleTimestamp, isFromCache = false, currentTimeMs = nowMs))
        assertFalse(DeviceActivityMonitor.isNodeOnline(staleTimestamp, isFromCache = true, currentTimeMs = nowMs))
    }

    @Test
    fun formatRelativeLastSeen_formatsAllBucketsAccurately() {
        val nowMs = 1_750_000_000_000L
        assertEquals(
            "Never connected",
            DeviceActivityMonitor.formatRelativeLastSeen(null, isOnline = false, currentTimeMs = nowMs),
        )
        assertEquals(
            "Active just now",
            DeviceActivityMonitor.formatRelativeLastSeen(
                Timestamp(Date(nowMs - 15_000L)),
                isOnline = true,
                currentTimeMs = nowMs,
            ),
        )
        assertEquals(
            "Last seen 3m ago",
            DeviceActivityMonitor.formatRelativeLastSeen(
                Timestamp(Date(nowMs - 180_000L)),
                isOnline = false,
                currentTimeMs = nowMs,
            ),
        )
        assertEquals(
            "Last seen 2h ago",
            DeviceActivityMonitor.formatRelativeLastSeen(
                Timestamp(Date(nowMs - 7_200_000L)),
                isOnline = false,
                currentTimeMs = nowMs,
            ),
        )
        assertEquals(
            "Last seen 1d ago",
            DeviceActivityMonitor.formatRelativeLastSeen(
                Timestamp(Date(nowMs - 86_400_000L)),
                isOnline = false,
                currentTimeMs = nowMs,
            ),
        )
    }

    @Test
    fun evaluateAll_tracksOnlineCountsAcrossMixedDevices() {
        val nowMs = 1_750_000_000_000L
        val devices = listOf(
            Device(deviceId = "d1", name = "Living Room", lastSeen = Timestamp(Date(nowMs - 10_000L))),
            Device(deviceId = "d2", name = "Bedroom", lastSeen = Timestamp(Date(nowMs - 90_000L))),
            Device(deviceId = "d3", name = "Garage", lastSeen = null),
        )

        val evaluated = DeviceActivityMonitor.evaluateAll(devices, isFromCache = false, currentTimeMs = nowMs)
        assertTrue(evaluated["d1"]!!.isOnline)
        assertEquals("Active just now", evaluated["d1"]!!.relativeLastSeen)
        assertFalse(evaluated["d2"]!!.isOnline)
        assertEquals("Last seen 1m ago", evaluated["d2"]!!.relativeLastSeen)
        assertFalse(evaluated["d3"]!!.isOnline)
        assertEquals("Never connected", evaluated["d3"]!!.relativeLastSeen)
    }

    @Test
    fun tickerFlow_emitsPeriodically() = runTest {
        val ticks = DeviceActivityMonitor.tickerFlow(intervalMs = 10L).take(3).toList()
        assertEquals(3, ticks.size)
    }
}
