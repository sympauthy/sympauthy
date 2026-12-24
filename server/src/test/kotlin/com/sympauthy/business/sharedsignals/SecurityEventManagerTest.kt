package com.sympauthy.business.sharedsignals

import com.sympauthy.business.audit.AuditActivity
import com.sympauthy.business.claim.GeneratedClaimsManager
import com.sympauthy.business.client.ClientKind
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.grant.Grant
import com.sympauthy.business.grant.ToldSession
import com.sympauthy.data.consent.ConsentEntity
import com.sympauthy.data.consent.ConsentRepository
import com.sympauthy.platform.queue.NewQueueItem
import com.sympauthy.platform.queue.QueueManager
import io.micronaut.serde.ObjectMapper
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.time.Duration
import java.time.ZoneOffset
import java.util.*

@ExtendWith(MockKExtension::class)
class SecurityEventManagerTest {

    private val clientManager = mockk<ClientManager>()

    private val consentRepository = mockk<ConsentRepository>()

    private val queueManager = mockk<QueueManager>()

    private val mapper = QueuedSecurityEventMapper(ObjectMapper.getDefault())

    private val manager = SecurityEventManager(
        clientManager, consentRepository, GeneratedClaimsManager(mockk(), mockk()), mapper, queueManager
    )

    private val userId = UUID.randomUUID()

    private val grantId = UUID.randomUUID()

    private val grant = mockk<Grant> {
        every { id } returns grantId
    }

    private val queued = slot<List<NewQueueItem>>()

    private fun consentTo(vararg audienceIds: String) = audienceIds.map { audienceId ->
        mockk<ConsentEntity> {
            every { this@mockk.audienceId } returns audienceId
            every { clientId } returns null
        }
    }

    private fun consentToClient(audienceId: String, clientId: String) = mockk<ConsentEntity> {
        every { this@mockk.audienceId } returns audienceId
        every { this@mockk.clientId } returns clientId
    }

    private fun eventsQueued(): List<QueuedSecurityEvent> = queued.captured.map {
        mapper.toQueuedSecurityEvent(SecurityEventType.ofKindOrNull(it.kind)!!, it.payload)
    }

    @Test
    fun `queueSessionRevoked - Draw the event from the grant's Logoff, for as long as its session says`() = runTest {
        coEvery { queueManager.enqueueAll(capture(queued)) } returns Unit
        val logoff = recordedEventOf(AuditActivity.LOGOFF, userId, administratorActor(), sessionId = grantId)
        val session = ToldSession(clientOf(receivers = listOf(streamReceiverOf())), Duration.ofDays(30))

        manager.queueSessionRevoked(mapOf(grant to logoff), mapOf(grantId to session))

        val item = queued.captured.single()
        assertEquals("receiver:risk", item.destination)
        assertEquals("session_revoked", item.kind)
        assertEquals(Duration.ofDays(30), item.maxAge)
        val event = eventsQueued().single() as QueuedSessionRevoked
        assertEquals("my-app", event.clientId)
        assertEquals(logoff.correlationId.toString(), event.transactionId)
        assertEquals(userId.toString(), event.subject)
        assertEquals(grantId.toString(), event.sessionId)
        assertEquals(logoff.time.toInstant(ZoneOffset.UTC), event.eventDate)
        assertEquals(InitiatingEntity.ADMIN, event.initiatingEntity)
    }

    @Test
    fun `queueSessionRevoked - Queue nothing where the stream does not list it, or the session is not told`() =
        runTest {
            coEvery { queueManager.enqueueAll(emptyList()) } returns Unit
            val logoff = recordedEventOf(AuditActivity.LOGOFF, userId, sessionId = grantId)
            val unlisted = clientOf(
                receivers = listOf(streamReceiverOf(events = setOf(SecurityEventType.CREDENTIAL_CHANGE)))
            )

            manager.queueSessionRevoked(mapOf(grant to logoff), mapOf(grantId to ToldSession(unlisted, null)))
            manager.queueSessionRevoked(mapOf(grant to logoff), emptyMap())

            coVerify(exactly = 0) { queueManager.enqueueAll(match { it.isNotEmpty() }) }
        }

    @Test
    fun `queueCredentialChange - Go to every first-party client whose audience the person consented to`() =
        runTest {
            coEvery { queueManager.enqueueAll(capture(queued)) } returns Unit
            coEvery { clientManager.listClients() } returns listOf(
                clientOf("my-app", "default", listOf(streamReceiverOf())),
                clientOf("other-app", "default", listOf(streamReceiverOf())),
                clientOf("elsewhere", "other", listOf(streamReceiverOf())),
                clientOf("no-stream", "default")
            )
            coEvery { consentRepository.findByUserIdAndRevokedAtIsNull(userId) } returns consentTo("default")
            val reset = recordedEventOf(AuditActivity.PASSWORD_RESET, userId)

            manager.queueCredentialChange(reset, CredentialType.PASSWORD, CredentialChangeType.UPDATE)

            assertTrue(queued.captured.all { it.maxAge == null })
            val events = eventsQueued().map { it as QueuedCredentialChange }
            assertEquals(listOf("my-app", "other-app"), events.map { it.clientId })
            events.forEach {
                assertEquals(reset.correlationId.toString(), it.transactionId)
                assertEquals(InitiatingEntity.USER, it.initiatingEntity)
                assertEquals(CredentialType.PASSWORD, it.credentialType)
                assertEquals(CredentialChangeType.UPDATE, it.changeType)
            }
        }

    @Test
    fun `queueCredentialChange - Go to a third-party client only where the person consented to it`() = runTest {
        coEvery { queueManager.enqueueAll(capture(queued)) } returns Unit
        coEvery { clientManager.listClients() } returns listOf(
            clientOf("my-app", "default", listOf(streamReceiverOf())),
            clientOf("partner", "default", listOf(streamReceiverOf())).copy(kind = ClientKind.THIRD_PARTY),
            clientOf("other-partner", "default", listOf(streamReceiverOf())).copy(kind = ClientKind.THIRD_PARTY)
        )
        coEvery { consentRepository.findByUserIdAndRevokedAtIsNull(userId) } returns
            listOf(consentToClient("default", "partner"))

        manager.queueCredentialChange(
            recordedEventOf(AuditActivity.PASSWORD_RESET, userId), CredentialType.PASSWORD, CredentialChangeType.UPDATE
        )

        assertEquals(listOf("partner"), eventsQueued().map { it.clientId })
    }

    @Test
    fun `withCredentialChangesHeld - Count the consents the block wrote after the change`() = runTest {
        coEvery { queueManager.enqueueAll(capture(queued)) } returns Unit
        coEvery { clientManager.listClients() } returns listOf(clientOf(receivers = listOf(streamReceiverOf())))
        var consents = consentTo()
        coEvery { consentRepository.findByUserIdAndRevokedAtIsNull(userId) } answers { consents }

        manager.withCredentialChangesHeld {
            manager.queueCredentialChange(
                recordedEventOf(AuditActivity.ENABLE_MFA_FACTORS, userId),
                CredentialType.APP,
                CredentialChangeType.CREATE
            )
            coVerify(exactly = 0) { queueManager.enqueueAll(any()) }
            consents = consentTo("default")
        }

        assertEquals(listOf("my-app"), eventsQueued().map { it.clientId })
    }

    @Test
    fun `queueVerification - Queue the state the client sent, worth delivering for ten minutes`() = runTest {
        val payload = slot<String>()
        coEvery {
            queueManager.enqueue("receiver:risk", "verification", capture(payload), Duration.ofMinutes(10))
        } returns Unit
        val receiver = streamReceiverOf()
        val stream = SharedSignalsStream(clientOf(receivers = listOf(receiver)), receiver)

        manager.queueVerification(stream, "state")

        val event = mapper.toQueuedSecurityEvent(SecurityEventType.VERIFICATION, payload.captured)
        assertEquals("state", (event as QueuedVerification).state)
        assertEquals("my-app", event.clientId)
    }
}
