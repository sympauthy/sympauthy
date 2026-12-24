package com.sympauthy.business.token

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.audience.FirstPartyConsent
import com.sympauthy.business.claim.GeneratedClaimsManager
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientKind
import com.sympauthy.business.client.GrantType
import com.sympauthy.business.grant.Grant
import com.sympauthy.business.receiver.Receiver
import com.sympauthy.business.receiver.ReceiverAuthorization
import com.sympauthy.business.receiver.ReceiverBackchannelLogout
import com.sympauthy.platform.queue.NewQueueItem
import com.sympauthy.platform.queue.QueueManager
import io.micronaut.serde.ObjectMapper
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI
import java.time.Duration
import java.util.*

@ExtendWith(MockKExtension::class)
class LogoutTokenManagerTest {

    private val generatedClaimsManager = mockk<GeneratedClaimsManager>()

    private val queueManager = mockk<QueueManager>()

    private val mapper = QueuedLogoutTokenMapper(ObjectMapper.getDefault())

    private val manager = LogoutTokenManager(generatedClaimsManager, mapper, queueManager)

    private fun logoutReceiver(id: String) = Receiver(
        id = id,
        backchannelLogout = ReceiverBackchannelLogout(URI.create("https://$id.example.com/backchannel-logout"))
    )

    private val webhookOnly = Receiver(
        id = "webhook",
        authorization = ReceiverAuthorization(url = URI.create("https://webhook.example.com"), secret = "secret")
    )

    private fun client(vararg receivers: Receiver) = Client(
        id = "my-app",
        secret = "secret",
        audience = Audience(id = "default", tokenAudience = "default", firstPartyConsent = FirstPartyConsent.AUTOMATIC),
        allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
        authorizationFlow = null,
        receivers = receivers.toList(),
        kind = ClientKind.FIRST_PARTY
    )

    private val userId = UUID.randomUUID()

    private val grant = mockk<Grant> {
        every { id } returns UUID.randomUUID()
        every { this@mockk.userId } returns this@LogoutTokenManagerTest.userId
        every { clientId } returns "my-app"
    }

    @Test
    fun `isSentFor - Answer whether a receiver of the client declares backchannel-logout`() = runTest {
        assertTrue(manager.isSentFor(client(webhookOnly, logoutReceiver("backend"))))
        assertFalse(manager.isSentFor(client(webhookOnly)))
    }

    @Test
    fun `queueLogoutTokens - Queue one token per receiver of the client declaring backchannel-logout`() = runTest {
        every { generatedClaimsManager.computeSubject(userId) } returns userId.toString()
        val payload = mapper.toPayload(
            QueuedLogoutToken(clientId = "my-app", subject = userId.toString(), sessionId = grant.id.toString())
        )
        coEvery {
            queueManager.enqueueAll(
                listOf(
                    NewQueueItem("receiver:backend", LogoutTokenManager.KIND, payload, null),
                    NewQueueItem("receiver:risk", LogoutTokenManager.KIND, payload, null)
                )
            )
        } returns Unit

        manager.queueLogoutTokens(
            client(logoutReceiver("backend"), webhookOnly, logoutReceiver("risk")),
            mapOf(grant to null)
        )
    }

    @Test
    fun `queueLogoutTokens - Queue a token worth delivering for as long as given`() = runTest {
        every { generatedClaimsManager.computeSubject(userId) } returns userId.toString()
        coEvery {
            queueManager.enqueueAll(match { items -> items.single().maxAge == Duration.ofDays(30) })
        } returns Unit

        manager.queueLogoutTokens(client(logoutReceiver("backend")), mapOf(grant to Duration.ofDays(30)))
    }

    @Test
    fun `queueLogoutTokens - Queue nothing for a client no receiver tells`() = runTest {
        manager.queueLogoutTokens(client(webhookOnly), mapOf(grant to null))

        coVerify(exactly = 0) { queueManager.enqueueAll(any()) }
    }
}
