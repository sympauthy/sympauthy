package com.sympauthy.api.ssf

import com.sympauthy.api.exception.LocalizedHttpException
import com.sympauthy.business.client.Client
import com.sympauthy.business.scope.ClientScope
import com.sympauthy.business.sharedsignals.SharedSignalsStream
import com.sympauthy.business.sharedsignals.SharedSignalsStreamManager
import com.sympauthy.business.sharedsignals.VerificationRequestResult
import com.sympauthy.business.sharedsignals.clientOf
import com.sympauthy.business.sharedsignals.streamReceiverOf
import com.sympauthy.config.auth.EnabledAuthConfig
import com.sympauthy.security.ClientAuthentication
import io.micronaut.http.HttpHeaders.RETRY_AFTER
import io.micronaut.http.HttpStatus
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(MockKExtension::class)
class SharedSignalsStreamControllerTest {

    private val streamManager = mockk<SharedSignalsStreamManager>()

    private val authConfig = EnabledAuthConfig(
        issuer = "https://auth.example.com",
        token = mockk(),
        authorizationCode = mockk(),
        interactiveFlow = mockk(),
        grant = mockk(),
        identifierClaims = emptyList(),
        userMergingEnabled = false,
        byPassword = mockk()
    )

    private val controller = SharedSignalsStreamController(
        streamManager, StreamConfigurationResourceMapper(), authConfig
    )

    private val receiver = streamReceiverOf()

    private val client = clientOf(receivers = listOf(receiver))

    private val stream = SharedSignalsStream(client, receiver, receiver.sharedSignals!!)

    private val other = clientOf(id = "other-app")

    private fun authenticationOf(client: Client) =
        ClientAuthentication(mockk(), client, listOf(ClientScope("ssf:stream:read")))

    private fun transmitting(value: Boolean = true) {
        coEvery { streamManager.isTransmitting() } returns value
    }

    /** Answer [stream] as the stream of `my-app`, and none for `other-app`, for whichever [clients] are read. */
    private fun streams(vararg clients: Client) {
        if (client in clients) every { streamManager.findStreamOrNull(client) } returns stream
        if (other in clients) every { streamManager.findStreamOrNull(other) } returns null
    }

    @Test
    fun `getStreamConfiguration - Answers 404 while no client has a stream`() = runTest {
        transmitting(false)

        val exception = assertThrows<LocalizedHttpException> {
            controller.getStreamConfiguration(authenticationOf(client), null)
        }

        assertEquals(HttpStatus.NOT_FOUND, exception.status)
    }

    @Test
    fun `getStreamConfiguration - Lists the client's stream, without its header`() = runTest {
        transmitting()
        streams(client)

        val body = controller.getStreamConfiguration(authenticationOf(client), null).body()

        val resource = (body as List<*>).single() as StreamConfigurationResource
        assertEquals("my-app", resource.streamId)
        assertEquals("my-app", resource.audience)
        assertEquals("https://auth.example.com", resource.issuer)
        assertEquals(resource.eventsRequested, resource.eventsDelivered)
        assertEquals("https://risk.example.com/ssf/events", resource.delivery.endpointUrl)
        assertEquals(60, resource.minVerificationInterval)
    }

    @Test
    fun `getStreamConfiguration - Lists nothing for a client with no stream, and hides another client's`() =
        runTest {
            transmitting()
            streams(other)

            assertEquals(emptyList<Any>(), controller.getStreamConfiguration(authenticationOf(other), null).body())
            val exception = assertThrows<LocalizedHttpException> {
                controller.getStreamConfiguration(authenticationOf(other), "my-app")
            }
            assertEquals(HttpStatus.NOT_FOUND, exception.status)
        }

    @Test
    fun `getStreamStatus - Answers enabled, 400 without a stream_id, 404 for another client's`() = runTest {
        transmitting()
        streams(client)

        assertEquals("enabled", controller.getStreamStatus(authenticationOf(client), "my-app").status)
        assertEquals(
            HttpStatus.BAD_REQUEST,
            assertThrows<LocalizedHttpException> { controller.getStreamStatus(authenticationOf(client), null) }.status
        )
        assertEquals(
            HttpStatus.NOT_FOUND,
            assertThrows<LocalizedHttpException> {
                controller.getStreamStatus(authenticationOf(client), "other-app")
            }.status
        )
    }

    @Test
    fun `createStream - Refuses every change to a stream with 403`() = runTest {
        transmitting()

        listOf<suspend () -> Unit>(
            { controller.createStream() },
            { controller.replaceStream() },
            { controller.updateStream() },
            { controller.deleteStream() },
            { controller.updateStreamStatus() }
        ).forEach { change ->
            val exception = assertThrows<LocalizedHttpException> { change() }
            assertEquals(HttpStatus.FORBIDDEN, exception.status)
            assertEquals("ssf.stream.read_only", exception.detailsId)
        }
    }

    @Test
    fun `requestVerification - Queues the event, or answers 429 with the seconds left`() = runTest {
        transmitting()
        streams(client)
        coEvery { streamManager.requestVerification(stream, "state") } returns VerificationRequestResult.Accepted

        controller.requestVerification(authenticationOf(client), StreamVerificationInputResource("my-app", "state"))

        coVerify { streamManager.requestVerification(stream, "state") }

        coEvery { streamManager.requestVerification(stream, null) } returns VerificationRequestResult.TooEarly(42)
        val exception = assertThrows<LocalizedHttpException> {
            controller.requestVerification(authenticationOf(client), StreamVerificationInputResource("my-app"))
        }
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, exception.status)
        assertEquals(mapOf(RETRY_AFTER to "42"), exception.headers)
    }
}
