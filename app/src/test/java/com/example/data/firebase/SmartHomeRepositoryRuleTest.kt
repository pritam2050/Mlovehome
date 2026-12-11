package com.example.data.firebase

import com.example.base.FirestoreEmulatorTestBase
import com.example.data.model.Endpoint
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SmartHomeRepositoryRuleTest : FirestoreEmulatorTestBase() {

    @Test
    fun createRoomDeviceAndToggleRelay_authenticatedOwner_succeedsAndStreamsRealtime() = runBlocking {
        val aliceUid = signInTestUser(ALICE_EMAIL)
        val repo = SmartHomeRepository(firestore, auth)

        val profileResult = withTimeout(DEFAULT_TIMEOUT_MS) {
            repo.ensureUserProfile(aliceUid, ALICE_EMAIL, "Alice")
        }
        assertTrue(profileResult.isSuccess)

        val roomId = withTimeout(DEFAULT_TIMEOUT_MS) {
            repo.createRoom("Living Room", "weekend").getOrThrow()
        }
        assertTrue(roomId.isNotBlank())

        val deviceId = withTimeout(DEFAULT_TIMEOUT_MS) {
            repo.createDevice(
                roomId = roomId,
                name = "ESP32 Living Hub",
                macAddress = "AA:BB:CC:DD:EE:01",
                localIp = "192.168.1.42",
                boardType = com.example.data.model.Device.BOARD_ESP32,
            ).getOrThrow()
        }
        assertTrue(deviceId.isNotBlank())

        val endpointId = withTimeout(DEFAULT_TIMEOUT_MS) {
            repo.createEndpoint(
                deviceId = deviceId,
                name = "5V Relay Lamp",
                type = Endpoint.TYPE_RELAY,
                pin = "GPIO2",
                relayState = false
            ).getOrThrow()
        }
        assertTrue(endpointId.isNotBlank())

        withTimeout(DEFAULT_TIMEOUT_MS) {
            repo.updateEndpoint(endpointId, "Ceiling Fan", "GPIO4").getOrThrow()
            repo.toggleRelay(endpointId, true).getOrThrow()
        }

        val endpoints = withTimeout(FLOW_TIMEOUT_MS) {
            repo.observeUserEndpoints(aliceUid).first { list ->
                list.any { it.endpointId == endpointId && it.relayState && it.pin == "GPIO4" }
            }
        }
        assertTrue(endpoints.any { it.endpointId == endpointId && it.relayState && it.name == "Ceiling Fan" })
    }

    @Test
    fun getDeviceById_crossUserAccess_failsWithPermissionDenied() = runBlocking {
        signInTestUser(ALICE_EMAIL)
        val aliceRepo = SmartHomeRepository(firestore, auth)
        val roomId = withTimeout(DEFAULT_TIMEOUT_MS) {
            aliceRepo.createRoom("Alice Study", "computer").getOrThrow()
        }
        val deviceId = withTimeout(DEFAULT_TIMEOUT_MS) {
            aliceRepo.createDevice(
                roomId = roomId,
                name = "Alice NodeMCU",
                macAddress = "11:22:33:44:55:66"
            ).getOrThrow()
        }

        signInTestUser(BOB_EMAIL)
        val bobRepo = SmartHomeRepository(firestore, auth)
        val result = withTimeout(DEFAULT_TIMEOUT_MS) {
            bobRepo.getDeviceById(deviceId)
        }
        assertTrue(result.isFailure)
        val exception = result.exceptionOrNull() as? FirebaseFirestoreException
            ?: result.exceptionOrNull()?.unwrapFirestoreException()
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, exception?.code)
    }

    @Test
    fun observeUserDevices_unauthenticatedUser_failsWithPermissionDenied() = runBlocking {
        auth.signOut()
        val repo = SmartHomeRepository(firestore, auth)

        try {
            withTimeout(FLOW_TIMEOUT_MS) {
                repo.observeUserDevices("alice_unauth_test").first()
            }
            fail("Expected PERMISSION_DENIED when observing devices while signed out")
        } catch (e: Exception) {
            val firestoreException = checkNotNull(e.unwrapFirestoreException()) {
                "Expected nested FirebaseFirestoreException, got $e"
            }
            assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, firestoreException.code)
        }
    }

    private companion object {
        const val ALICE_EMAIL = "alice.smarthome@test.com"
        const val BOB_EMAIL = "bob.smarthome@test.com"
        const val DEFAULT_TIMEOUT_MS = 5000L
        const val FLOW_TIMEOUT_MS = 3000L
    }
}
