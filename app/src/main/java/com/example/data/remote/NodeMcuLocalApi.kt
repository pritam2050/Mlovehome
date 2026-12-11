package com.example.data.remote

import com.squareup.moshi.JsonClass
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path

@JsonClass(generateAdapter = true)
data class NodeMcuStatusResponse(
    val nodeId: String = "",
    val macAddress: String = "",
    val ipAddress: String = "",
    val rssi: Int = -65,
    val uptimeSec: Long = 0L,
    val analogA0: Int = 0,
    val relays: Map<String, Boolean> = emptyMap(),
    val firmwareVersion: String = "v2.4.1-nodemcu",
)

@JsonClass(generateAdapter = true)
data class AnalogSensorResponse(
    val pin: String = "A0",
    val rawValue: Int = 0,
    val voltage: Double = 0.0,
    val unit: String = "raw",
    val timestampMs: Long = 0L,
)

@JsonClass(generateAdapter = true)
data class RelayCommandRequest(
    val pin: String,
    val state: Boolean,
)

@JsonClass(generateAdapter = true)
data class RelayCommandResponse(
    val success: Boolean = false,
    val pin: String = "",
    val state: Boolean = false,
    val message: String = "",
)

/**
 * Retrofit service interface for direct LAN IP HTTP communication
 * with custom NodeMCU (ESP8266) firmware running on port 80.
 */
interface NodeMcuLocalApi {
    @GET("status")
    suspend fun getStatus(): NodeMcuStatusResponse

    @GET("analog/a0")
    suspend fun readAnalogA0(): AnalogSensorResponse

    @POST("relay/{pin}")
    suspend fun setRelayState(
        @Path("pin") pin: String,
        @Body request: RelayCommandRequest,
    ): RelayCommandResponse

    @GET("relay/{pin}/{action}")
    suspend fun triggerRelayGet(
        @Path("pin") pin: String,
        @Path("action") action: String, // "on" or "off"
    ): RelayCommandResponse
}
