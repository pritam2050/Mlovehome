package com.example.data.remote

import com.squareup.moshi.JsonClass
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path

// --- google-smart-home Cloud Function ---

@JsonClass(generateAdapter = true)
data class GoogleSmartHomeRequest(
    val requestId: String,
    val action: String, // "LINK", "SYNC", "QUERY", "EXECUTE", "UNLINK"
    val userId: String,
    val deviceIds: List<String> = emptyList(),
    val authCode: String? = null,
)

@JsonClass(generateAdapter = true)
data class GoogleSmartHomeResponse(
    val requestId: String = "",
    val linked: Boolean = false,
    val status: String = "",
    val message: String = "",
)

// --- alexa-smart-home Cloud Function ---

@JsonClass(generateAdapter = true)
data class AlexaSmartHomeRequest(
    val directive: String, // "LinkAccount", "Discover", "TurnOn", "TurnOff", "ReportState"
    val userId: String,
    val endpointId: String? = null,
    val amazonAuthCode: String? = null,
)

@JsonClass(generateAdapter = true)
data class AlexaSmartHomeResponse(
    val linked: Boolean = false,
    val status: String = "",
    val message: String = "",
)

// --- device-api Cloud Function ---

@JsonClass(generateAdapter = true)
data class CloudRelayCommandRequest(
    val endpointId: String,
    val pin: String,
    val relayState: Boolean,
)

@JsonClass(generateAdapter = true)
data class CloudDeviceCommandResponse(
    val success: Boolean = false,
    val deviceId: String = "",
    val analogA0: Int? = null,
    val message: String = "",
)

@JsonClass(generateAdapter = true)
data class ClaimNodeRequest(
    val macAddress: String,
    val roomId: String,
    val name: String,
)

// --- verify-otp Cloud Function ---

@JsonClass(generateAdapter = true)
data class SendOtpRequest(
    val phoneNumber: String,
    val uid: String? = null,
)

@JsonClass(generateAdapter = true)
data class VerifyOtpRequest(
    val phoneNumber: String,
    val otpCode: String,
    val uid: String? = null,
)

@JsonClass(generateAdapter = true)
data class OtpResponse(
    val success: Boolean = false,
    val verified: Boolean = false,
    val message: String = "",
    val sessionToken: String? = null,
)

/**
 * Retrofit API interface for Firebase Cloud Functions:
 * - google-smart-home
 * - alexa-smart-home
 * - device-api
 * - verify-otp
 */
interface CloudFunctionsApi {
    @POST("google-smart-home")
    suspend fun invokeGoogleSmartHome(
        @Header("Authorization") bearerToken: String,
        @Body request: GoogleSmartHomeRequest,
    ): GoogleSmartHomeResponse

    @POST("alexa-smart-home")
    suspend fun invokeAlexaSmartHome(
        @Header("Authorization") bearerToken: String,
        @Body request: AlexaSmartHomeRequest,
    ): AlexaSmartHomeResponse

    @GET("device-api/devices/{deviceId}/telemetry")
    suspend fun getDeviceTelemetry(
        @Header("Authorization") bearerToken: String,
        @Path("deviceId") deviceId: String,
    ): CloudDeviceCommandResponse

    @POST("device-api/devices/{deviceId}/relay")
    suspend fun triggerCloudRelay(
        @Header("Authorization") bearerToken: String,
        @Path("deviceId") deviceId: String,
        @Body request: CloudRelayCommandRequest,
    ): CloudDeviceCommandResponse

    @POST("device-api/devices/claim")
    suspend fun claimUnassignedNode(
        @Header("Authorization") bearerToken: String,
        @Body request: ClaimNodeRequest,
    ): CloudDeviceCommandResponse

    @POST("verify-otp/send")
    suspend fun sendPhoneOtp(
        @Body request: SendOtpRequest,
    ): OtpResponse

    @POST("verify-otp/verify")
    suspend fun verifyPhoneOtp(
        @Body request: VerifyOtpRequest,
    ): OtpResponse
}
