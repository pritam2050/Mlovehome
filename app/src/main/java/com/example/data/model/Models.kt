package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import java.util.Locale

@Keep
@IgnoreExtraProperties
data class Room(
    @DocumentId val roomId: String = "",
    val name: String = "",
    val icon: String = "weekend",
    val userId: String = "",
    val homeId: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val effectiveHomeId: String
        get() = homeId.ifBlank { userId }
}

@Keep
@IgnoreExtraProperties
data class Device(
    @DocumentId val deviceId: String = "",
    val roomId: String = UNASSIGNED,
    val userId: String = UNASSIGNED,
    val homeId: String = "",
    val name: String = "",
    val macAddress: String = "",
    val localIp: String = "",
    val boardType: String = BOARD_ESP8266,
    val status: String = STATUS_OFFLINE,
    val firmwareVersion: String? = null,
    val rssi: Int = 0,
    val wifiConnected: Boolean = false,
    val lastSeen: Timestamp? = null,
    val relays: Map<String, Boolean> = emptyMap(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val isOnline: Boolean get() = status == STATUS_ONLINE
    val isEsp32: Boolean get() = boardType.equals(BOARD_ESP32, ignoreCase = true)
    val effectiveHomeId: String get() = homeId.ifBlank { userId }

    companion object {
        const val STATUS_ONLINE = "online"
        const val STATUS_OFFLINE = "offline"
        const val UNASSIGNED = "unassigned"
        const val BOARD_ESP8266 = "ESP8266"
        const val BOARD_ESP32 = "ESP32"
    }
}

@Keep
@IgnoreExtraProperties
data class Endpoint(
    @DocumentId val endpointId: String = "",
    val deviceId: String = "",
    val userId: String = "",
    val homeId: String = "",
    val name: String = "",
    val type: String = TYPE_RELAY,
    val pin: String = "D1",
    val relayState: Boolean = false,
    val analogValue: Long = 0L,
    val unit: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val isRelay: Boolean get() = type == TYPE_RELAY
    val isAnalogSensor: Boolean get() = type == TYPE_ANALOG_SENSOR
    val effectiveHomeId: String get() = homeId.ifBlank { userId }

    val normalizedPercent: Float
        get() = normalizedPercentForBoard(isEsp32 = false)

    fun normalizedPercentForBoard(isEsp32: Boolean): Float {
        val maxRaw = if (isEsp32) 4095L else 1023L
        return analogValue.coerceIn(0L, maxRaw) / maxRaw.toFloat()
    }

    val voltageFormatted: String
        get() = String.format(Locale.US, "%.2fV", normalizedPercent * 3.3f)

    companion object {
        const val TYPE_RELAY = "5v_relay"
        const val TYPE_ANALOG_SENSOR = "analog_sensor"
    }
}

@Keep
@IgnoreExtraProperties
data class AdminNotification(
    @DocumentId val notificationId: String = "",
    val type: String = TYPE_NODE_UNASSIGNED,
    val title: String = "",
    val message: String = "",
    val deviceId: String? = null,
    val requesterUid: String? = null,
    val requesterEmail: String? = null,
    val resolved: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    companion object {
        const val TYPE_NODE_UNASSIGNED = "node_unassigned"
        const val TYPE_ACCESS_REQUEST = "access_request"
        const val TYPE_FIRMWARE_ALERT = "firmware_alert"
    }
}
