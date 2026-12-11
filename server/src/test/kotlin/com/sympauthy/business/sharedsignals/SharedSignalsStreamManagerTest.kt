package com.sympauthy.business.sharedsignals

import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.data.sharedsignals.StreamVerificationEntity
import com.sympauthy.data.sharedsignals.StreamVerificationRepository
import io.micronaut.data.exceptions.EntityExistsException
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime

@ExtendWith(MockKExtension::class)
class SharedSignalsStreamManagerTest {

    private val clientManager = mockk<ClientManager>()

    private val repository = mockk<StreamVerificationRepository>()

    private val securityEventManager = mockk<SecurityEventManager>(relaxed = true)

    private val manager = SharedSignalsStreamManager(clientManager, repository, securityEventManager)

    private val receiver = streamReceiverOf()

    private val client = clientOf(receivers = listOf(receiver))

    private val stream = SharedSignalsStream(client, receiver)

    private val now = LocalDateTime.of(2026, 12, 11, 10, 0, 0)

    @Test
    fun `isTransmitting - Answers whether some client has a stream`() = runTest {
        coEvery { clientManager.listClients() } returns listOf(clientOf("other"), client)
        assertTrue(manager.isTransmitting())

        coEvery { clientManager.listClients() } returns listOf(clientOf("other"))
        assertFalse(manager.isTransmitting())
    }

    @Test
    fun `findStreamOrNull - Answers the stream pushed to the receiver declaring shared-signals`() {
        assertEquals(stream, manager.findStreamOrNull(client))
        assertNull(manager.findStreamOrNull(clientOf()))
    }

    @Test
    fun `requestVerification - Queues the event where the interval has passed`() = runTest {
        coEvery { repository.now() } returns now
        coEvery { repository.recordIfDue("my-app", now, now.minusSeconds(60)) } returns 1

        assertEquals(VerificationRequestResult.Accepted, manager.requestVerification(stream, "state"))

        coVerify { securityEventManager.queueVerification(stream, "state") }
    }

    @Test
    fun `requestVerification - Refuses a state longer than 512 characters, before recording the request`() = runTest {
        val exception = assertThrows<BusinessException> { manager.requestVerification(stream, "s".repeat(513)) }

        assertEquals("ssf.verification.state_too_long", exception.detailsId)
        coVerify(exactly = 0) { repository.recordIfDue(any(), any(), any()) }
    }

    @Test
    fun `requestVerification - Refuses a first request another one recorded at the same time`() = runTest {
        coEvery { repository.now() } returns now
        coEvery {
            repository.recordIfDue("my-app", now, now.minusSeconds(60))
        } throws EntityExistsException("duplicate key")
        coEvery { repository.findById("my-app") } returns StreamVerificationEntity("my-app", now)

        assertEquals(VerificationRequestResult.TooEarly(60), manager.requestVerification(stream, null))

        coVerify(exactly = 0) { securityEventManager.queueVerification(any(), any()) }
    }

    @Test
    fun `requestVerification - Refuses within the interval, saying how many seconds are left`() = runTest {
        coEvery { repository.now() } returns now
        coEvery { repository.recordIfDue("my-app", now, now.minusSeconds(60)) } returns 0
        coEvery { repository.findById("my-app") } returns StreamVerificationEntity(
            clientId = "my-app",
            requestDate = now.minusSeconds(20).minusNanos(500_000_000)
        )

        assertEquals(VerificationRequestResult.TooEarly(40), manager.requestVerification(stream, "state"))

        coVerify(exactly = 0) { securityEventManager.queueVerification(any(), any()) }
    }
}
