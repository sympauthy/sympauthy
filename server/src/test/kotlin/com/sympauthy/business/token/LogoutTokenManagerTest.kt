package com.sympauthy.business.token

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.claim.GeneratedClaimsManager
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.client.GrantType
import com.sympauthy.business.grant.Grant
import com.sympauthy.business.receiver.Receiver
import com.sympauthy.business.receiver.ReceiverAuthorization
import com.sympauthy.business.receiver.ReceiverBackchannelLogout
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
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class LogoutTokenManagerTest {

    private val clientManager = mockk<ClientManager>()

    private val generatedClaimsManager = mockk<GeneratedClaimsManager>()

    private val queueManager = mockk<QueueManager>()

    private val mapper = QueuedLogoutTokenMapper(ObjectMapper.getDefault())

    private val manager = LogoutTokenManager(clientManager, generatedClaimsManager, mapper, queueManager)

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
        audience = Audience(id = "default", tokenAudience = "default"),
        allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
        authorizationFlow = null,
        receivers = receivers.toList()
    )

    private val userId = UUID.randomUUID()

    private val grant = mockk<Grant> {
        every { id } returns UUID.randomUUID()
        every { this@mockk.userId } returns this@LogoutTokenManagerTest.userId
        every { clientId } returns "my-app"
    }

    @Test
    fun `isSentFor - Answers whether a receiver of the client declares backchannel-logout`() = runTest {
        coEvery { clientManager.findClientByIdOrNull("my-app") } returns client(webhookOnly, logoutReceiver("backend"))
        coEvery { clientManager.findClientByIdOrNull("other-app") } returns client(webhookOnly)
        coEvery { clientManager.findClientByIdOrNull("gone") } returns null

        assertTrue(manager.isSentFor("my-app"))
        assertFalse(manager.isSentFor("other-app"))
        assertFalse(manager.isSentFor("gone"))
    }

    @Test
    fun `queueLogoutTokens - Queues one token per receiver of the client declaring backchannel-logout`() = runTest {
        coEvery { clientManager.findClientByIdOrNull("my-app") } returns client(
            logoutReceiver("backend"), webhookOnly, logoutReceiver("risk")
        )
        every { generatedClaimsManager.computeSubject(userId) } returns userId.toString()
        val payload = mapper.toPayload(
            QueuedLogoutToken(clientId = "my-app", subject = userId.toString(), sessionId = grant.id.toString())
        )
        coEvery { queueManager.enqueue(any(), LogoutTokenManager.KIND, payload, null) } returns Unit

        manager.queueLogoutTokens(grant, null)

        coVerify(exactly = 1) { queueManager.enqueue("receiver:backend", any(), any(), any()) }
        coVerify(exactly = 1) { queueManager.enqueue("receiver:risk", any(), any(), any()) }
        coVerify(exactly = 0) { queueManager.enqueue("receiver:webhook", any(), any(), any()) }
    }

    @Test
    fun `queueLogoutTokens - Queues a token worth delivering until the date given`() = runTest {
        coEvery { clientManager.findClientByIdOrNull("my-app") } returns client(logoutReceiver("backend"))
        every { generatedClaimsManager.computeSubject(userId) } returns userId.toString()
        coEvery {
            queueManager.enqueue("receiver:backend", LogoutTokenManager.KIND, any(), match { it.toDays() in 29..30 })
        } returns Unit

        manager.queueLogoutTokens(grant, LocalDateTime.now().plusDays(30))
    }

    @Test
    fun `queueLogoutTokens - Queues nothing for a client no receiver tells`() = runTest {
        coEvery { clientManager.findClientByIdOrNull("my-app") } returns client(webhookOnly)

        manager.queueLogoutTokens(grant, null)

        coVerify(exactly = 0) { queueManager.enqueue(any(), any(), any(), any()) }
    }
}
