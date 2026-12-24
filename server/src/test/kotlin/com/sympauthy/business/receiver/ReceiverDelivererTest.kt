package com.sympauthy.business.receiver

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.audience.FirstPartyConsent
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientKind
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.client.GrantType
import com.sympauthy.business.sharedsignals.CredentialChangeType
import com.sympauthy.business.sharedsignals.CredentialType
import com.sympauthy.business.sharedsignals.InitiatingEntity
import com.sympauthy.business.sharedsignals.QueuedCredentialChange
import com.sympauthy.business.sharedsignals.QueuedSecurityEvent
import com.sympauthy.business.sharedsignals.QueuedSecurityEventMapper
import com.sympauthy.business.sharedsignals.QueuedSessionRevoked
import com.sympauthy.business.sharedsignals.QueuedVerification
import com.sympauthy.business.sharedsignals.SecurityEventTokenGenerator
import com.sympauthy.business.sharedsignals.SecurityEventType
import com.sympauthy.business.token.LogoutTokenGenerator
import com.sympauthy.business.token.LogoutTokenManager
import com.sympauthy.business.token.QueuedLogoutToken
import com.sympauthy.business.token.QueuedLogoutTokenMapper
import com.sympauthy.client.backchannel.BackchannelLogoutClient
import com.sympauthy.client.sharedsignals.SecurityEventClient
import com.sympauthy.config.advanced.CircuitBreakerConfig
import com.sympauthy.config.advanced.CircuitBreakersConfig
import com.sympauthy.config.advanced.advancedConfigOf
import com.sympauthy.config.receiver.EnabledReceiversConfig
import com.sympauthy.platform.health.Condition
import com.sympauthy.platform.health.ConditionMonitor
import com.sympauthy.platform.health.RemoteCallMonitor
import com.sympauthy.platform.health.RemoteCallMonitor.Companion.REMOTE_CALL_DURATION
import com.sympauthy.platform.queue.DeliveryAttempt
import com.sympauthy.platform.queue.QueueItem
import com.sympauthy.platform.telemetry.InMemoryMetrics
import com.sympauthy.platform.telemetry.Outcome
import com.sympauthy.platform.telemetry.QueueMetrics.Companion.UNCONFIGURED
import com.sympauthy.platform.telemetry.attributes
import io.micronaut.http.HttpResponse
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.serde.ObjectMapper
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.net.ConnectException
import java.net.URI
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.util.*
import java.util.concurrent.TimeoutException

@ExtendWith(MockKExtension::class)
class ReceiverDelivererTest {

    private val endpoint = URI.create("https://app.example.com/backchannel-logout")

    private val backend = Receiver(id = "backend", backchannelLogout = ReceiverBackchannelLogout(endpoint))

    private val streamEndpoint = URI.create("https://risk.example.com/ssf/events")

    private val risk = Receiver(
        id = "risk",
        sharedSignals = ReceiverSharedSignals(
            endpoint = streamEndpoint,
            authorizationHeader = "Bearer secret",
            events = setOf(SecurityEventType.CREDENTIAL_CHANGE)
        )
    )

    private val webhookOnly = Receiver(
        id = "webhook",
        authorization = ReceiverAuthorization(url = URI.create("https://app.example.com/hook"), secret = "secret")
    )

    private val clientManager = mockk<ClientManager>()

    private val logoutTokenGenerator = mockk<LogoutTokenGenerator>()

    private val backchannelLogoutClient = mockk<BackchannelLogoutClient>()

    private val securityEventTokenGenerator = mockk<SecurityEventTokenGenerator>()

    private val securityEventClient = mockk<SecurityEventClient>()

    private val conditionMonitor = ConditionMonitor(
        CircuitBreakerConfig(failureThreshold = 1, openDuration = Duration.ofMinutes(1)).let {
            CircuitBreakersConfig(database = it, providers = it, receivers = it)
        }
    )

    private val metrics = InMemoryMetrics()

    private val mapper = QueuedLogoutTokenMapper(ObjectMapper.getDefault())

    private val token = QueuedLogoutToken(clientId = "my-app", subject = "subject", sessionId = "grant-id")

    private val deliverer = ReceiverDeliverer(
        uncheckedReceiversConfig = EnabledReceiversConfig(listOf(backend, webhookOnly, risk)),
        uncheckedAdvancedConfig = advancedConfigOf(),
        clientManager = clientManager,
        queuedLogoutTokenMapper = mapper,
        logoutTokenGenerator = logoutTokenGenerator,
        backchannelLogoutClient = backchannelLogoutClient,
        queuedSecurityEventMapper = QueuedSecurityEventMapper(ObjectMapper.getDefault()),
        securityEventTokenGenerator = securityEventTokenGenerator,
        securityEventClient = securityEventClient,
        conditionMonitor = conditionMonitor,
        remoteCallMonitor = RemoteCallMonitor(conditionMonitor, metrics.openTelemetry)
    )

    private fun item(destination: String = backend.queueDestination) = QueueItem(
        id = UUID.randomUUID(),
        destination = destination,
        kind = LogoutTokenManager.KIND,
        payload = mapper.toPayload(token),
        creationDate = LocalDateTime.now(),
        expirationDate = null,
        attemptCount = 0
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

    /** The client referencing [backend], and a logout token signed for it. */
    private fun referenced() {
        coEvery { clientManager.findClientByIdOrNull("my-app") } returns client(backend)
        coEvery { logoutTokenGenerator.generateLogoutToken(token) } returns "signed"
    }

    private fun answers(status: Int) {
        coEvery { backchannelLogoutClient.postLogoutToken(endpoint, "signed", Duration.ofSeconds(5)) } returns status
    }

    private fun fails(failure: Exception) {
        coEvery { backchannelLogoutClient.postLogoutToken(endpoint, "signed", Duration.ofSeconds(5)) } throws failure
    }

    private fun answeredWith(status: HttpStatus) =
        HttpClientResponseException(status.reason, HttpResponse.status<Any>(status))

    private fun recordedCall(outcome: String, errorType: String? = null) = metrics.count(
        REMOTE_CALL_DURATION,
        attributes(
            *listOfNotNull(
                "condition" to "receiver:backend",
                "operation" to ReceiverDeliverer.LOGOUT_OPERATION,
                "outcome" to outcome,
                errorType?.let { "error.type" to it }
            ).toTypedArray()
        )
    )

    @Test
    fun `destinations - List the receivers declaring backchannel-logout or shared-signals`() {
        assertEquals(setOf("receiver:backend", "receiver:risk"), deliverer.destinations)
    }

    private val securityEventMapper = QueuedSecurityEventMapper(ObjectMapper.getDefault())

    private fun securityEventItem(event: QueuedSecurityEvent) = QueueItem(
        id = UUID.randomUUID(),
        destination = risk.queueDestination,
        kind = event.type.kind,
        payload = securityEventMapper.toPayload(event),
        creationDate = LocalDateTime.now(),
        expirationDate = null,
        attemptCount = 0
    )

    private val credentialChange = QueuedCredentialChange(
        clientId = "my-app", id = "jti", issueDate = Instant.ofEpochSecond(1_765_000_000), transactionId = "txn",
        subject = "sub", eventDate = Instant.ofEpochSecond(1_765_000_000), initiatingEntity = InitiatingEntity.USER,
        credentialType = CredentialType.PASSWORD, changeType = CredentialChangeType.UPDATE
    )

    @Test
    fun `attempt - Push a Security Event Token with the receiver's header, recorded as a push`() = runTest {
        coEvery { clientManager.findClientByIdOrNull("my-app") } returns client(risk)
        coEvery { securityEventTokenGenerator.generateSecurityEventToken(credentialChange) } returns "set"
        coEvery {
            securityEventClient.pushSecurityEvent(streamEndpoint, "set", "Bearer secret", Duration.ofSeconds(5))
        } returns 202

        assertEquals(DeliveryAttempt.Delivered, deliverer.attempt(securityEventItem(credentialChange)))
        assertEquals(
            1,
            metrics.count(
                REMOTE_CALL_DURATION,
                attributes(
                    "condition" to "receiver:risk",
                    "operation" to ReceiverDeliverer.PUSH_OPERATION,
                    "outcome" to "success"
                )
            )
        )
    }

    @Test
    fun `attempt - Push a verification event, which no receiver lists`() = runTest {
        val verification = QueuedVerification(
            clientId = "my-app", id = "jti", issueDate = Instant.ofEpochSecond(1_765_000_000), state = null
        )
        coEvery { clientManager.findClientByIdOrNull("my-app") } returns client(risk)
        coEvery { securityEventTokenGenerator.generateSecurityEventToken(verification) } returns "set"
        coEvery { securityEventClient.pushSecurityEvent(streamEndpoint, "set", "Bearer secret", any()) } returns 202

        assertEquals(DeliveryAttempt.Delivered, deliverer.attempt(securityEventItem(verification)))
    }

    @Test
    fun `attempt - Give up a Security Event Token whose type the receiver no longer lists`() = runTest {
        val revoked = QueuedSessionRevoked(
            clientId = "my-app", id = "jti", issueDate = Instant.ofEpochSecond(1_765_000_000), transactionId = "txn",
            subject = "sub", eventDate = Instant.ofEpochSecond(1_765_000_000),
            initiatingEntity = InitiatingEntity.ADMIN, sessionId = "sid"
        )
        coEvery { clientManager.findClientByIdOrNull("my-app") } returns client(risk)

        assertEquals(
            DeliveryAttempt.Failed(Outcome.Error(UNCONFIGURED)),
            deliverer.attempt(securityEventItem(revoked))
        )
        coVerify(exactly = 0) { securityEventClient.pushSecurityEvent(any(), any(), any(), any()) }
    }

    @Test
    fun `owns - Own every receiver's destination, the configuration declaring it or not`() {
        assertTrue(deliverer.owns("receiver:gone"))
        assertFalse(deliverer.owns("mail"))
    }

    @Test
    fun `attempt - Deliver a logout token the endpoint answered with a 2xx`() = runTest {
        referenced()
        answers(200)

        assertEquals(DeliveryAttempt.Delivered, deliverer.attempt(item()))
        assertEquals(1, recordedCall("success"))
        assertFalse(conditionMonitor.isDegraded(Condition.Receiver("backend")))
    }

    @Test
    fun `attempt - Retry a logout token the endpoint answered with a 5xx, degrading the receiver`() = runTest {
        referenced()
        fails(answeredWith(HttpStatus.SERVICE_UNAVAILABLE))

        assertEquals(DeliveryAttempt.Retry, deliverer.attempt(item()))
        assertEquals(1, recordedCall("error", "503"))
        assertTrue(conditionMonitor.isDegraded(Condition.Receiver("backend")))
    }

    @Test
    fun `attempt - Retry a logout token the endpoint asked to try later with a 408 or a 429`() = runTest {
        referenced()
        fails(answeredWith(HttpStatus.TOO_MANY_REQUESTS))
        assertEquals(DeliveryAttempt.Retry, deliverer.attempt(item()))

        // A second receiver, so that the breaker the first attempt opened does not refuse the second.
        val other = Receiver(id = "other", backchannelLogout = ReceiverBackchannelLogout(endpoint))
        coEvery { clientManager.findClientByIdOrNull("my-app") } returns client(other)
        fails(answeredWith(HttpStatus.REQUEST_TIMEOUT))
        assertEquals(DeliveryAttempt.Retry, deliverer.attempt(item(other.queueDestination)))
    }

    @Test
    fun `attempt - Retry a logout token the endpoint did not answer in time, or could not be reached on`() =
        runTest {
            referenced()
            fails(TimeoutException("No answer within PT5S"))
            assertEquals(DeliveryAttempt.Retry, deliverer.attempt(item()))
            assertEquals(1, recordedCall("error", "timeout"))

            val other = Receiver(id = "other", backchannelLogout = ReceiverBackchannelLogout(endpoint))
            coEvery { clientManager.findClientByIdOrNull("my-app") } returns client(other)
            fails(ConnectException("Connection refused"))
            assertEquals(DeliveryAttempt.Retry, deliverer.attempt(item(other.queueDestination)))
        }

    @Test
    fun `attempt - Give up a logout token the endpoint answered with another 4xx, degrading the receiver`() =
        runTest {
            referenced()
            fails(answeredWith(HttpStatus.BAD_REQUEST))

            assertEquals(DeliveryAttempt.Refused, deliverer.attempt(item()))
            assertEquals(1, recordedCall("error", "400"))
            assertTrue(conditionMonitor.isDegraded(Condition.Receiver("backend")))
        }

    @Test
    fun `attempt - Give up a logout token the endpoint redirected, without following it`() = runTest {
        referenced()
        answers(302)

        assertEquals(DeliveryAttempt.Refused, deliverer.attempt(item()))
        assertEquals(1, recordedCall("error", "302"))
        assertTrue(conditionMonitor.isDegraded(Condition.Receiver("backend")))
    }

    @Test
    fun `attempt - Hand back, unattempted, a logout token whose receiver's breaker refuses the call`() = runTest {
        referenced()
        fails(answeredWith(HttpStatus.SERVICE_UNAVAILABLE))
        deliverer.attempt(item())

        assertEquals(DeliveryAttempt.Deferred, deliverer.attempt(item()))
        assertFalse(deliverer.isAttempting(backend.queueDestination))
        coVerify(exactly = 1) { backchannelLogoutClient.postLogoutToken(any(), any(), any()) }
    }

    @Test
    fun `attempt - Give up a logout token whose client no longer references its receiver`() = runTest {
        coEvery { clientManager.findClientByIdOrNull("my-app") } returns client(webhookOnly)

        assertEquals(DeliveryAttempt.Failed(Outcome.Error(UNCONFIGURED)), deliverer.attempt(item()))
        coVerify(exactly = 0) { backchannelLogoutClient.postLogoutToken(any(), any(), any()) }
    }

    @Test
    fun `attempt - Give up a logout token whose client is gone`() = runTest {
        coEvery { clientManager.findClientByIdOrNull("my-app") } returns null

        assertEquals(DeliveryAttempt.Failed(Outcome.Error(UNCONFIGURED)), deliverer.attempt(item()))
    }

    @Test
    fun `attempt - Give up a logout token whose receiver no longer declares backchannel-logout`() = runTest {
        coEvery { clientManager.findClientByIdOrNull("my-app") } returns client(webhookOnly)

        assertEquals(
            DeliveryAttempt.Failed(Outcome.Error(UNCONFIGURED)),
            deliverer.attempt(item(webhookOnly.queueDestination))
        )
    }

    @Test
    fun `attempt - Give up as its own failure a logout token that cannot be signed`() = runTest {
        coEvery { clientManager.findClientByIdOrNull("my-app") } returns client(backend)
        coEvery { logoutTokenGenerator.generateLogoutToken(token) } throws IllegalStateException("No key")

        assertEquals(
            DeliveryAttempt.Failed(Outcome.errorOf(IllegalStateException())),
            deliverer.attempt(item())
        )
        coVerify(exactly = 0) { backchannelLogoutClient.postLogoutToken(any(), any(), any()) }
    }

    @Test
    fun `attempt - Give up at once a logout token whose request could not be built`() = runTest {
        referenced()
        fails(IllegalArgumentException("Illegal character in path"))

        assertEquals(
            DeliveryAttempt.Failed(Outcome.errorOf(IllegalArgumentException())),
            deliverer.attempt(item())
        )
    }
}
