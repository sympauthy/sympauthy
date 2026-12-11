package com.sympauthy.business.scope.granting

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.client.AuthorizationWebhookOnFailure
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.client.GrantType
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2Authorize
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.receiver.Receiver
import com.sympauthy.business.receiver.ReceiverAuthorization
import com.sympauthy.business.scope.BuiltInGrantableScopeId
import com.sympauthy.business.scope.EnabledScope
import com.sympauthy.business.scope.GrantableUserScope
import com.sympauthy.business.scope.ScopeManager
import com.sympauthy.client.authorization.webhook.AuthorizationWebhookClient
import com.sympauthy.client.authorization.webhook.AuthorizationWebhookRequest
import com.sympauthy.client.authorization.webhook.AuthorizationWebhookResponse
import com.sympauthy.client.authorization.webhook.AuthorizationWebhookResult
import com.sympauthy.config.advanced.CircuitBreakersConfig
import com.sympauthy.platform.health.Condition
import com.sympauthy.platform.health.ConditionMonitor
import com.sympauthy.platform.health.RemoteCallMonitor
import io.micronaut.http.HttpResponse
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.opentelemetry.api.OpenTelemetry
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.net.URI
import java.util.*
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@ExtendWith(MockKExtension::class)
class AuthorizationWebhookUserScopeGrantingManagerTest {

    @MockK
    lateinit var clientManager: ClientManager

    @MockK
    lateinit var scopeManager: ScopeManager

    @MockK
    lateinit var authorizationWebhookClient: AuthorizationWebhookClient

    @MockK
    lateinit var authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager

    lateinit var conditionMonitor: ConditionMonitor

    lateinit var manager: AuthorizationWebhookUserScopeGrantingManager

    @BeforeEach
    fun setUp() {
        conditionMonitor = ConditionMonitor()
        manager = AuthorizationWebhookUserScopeGrantingManager(
            clientManagerProvider = { clientManager },
            scopeManager = scopeManager,
            authorizationWebhookClient = authorizationWebhookClient,
            authorizationManager = authorizationManager,
            remoteCallMonitor = RemoteCallMonitor(conditionMonitor, OpenTelemetry.noop())
        )
    }

    private val scope1 = GrantableUserScope("scope1", publishedIn = emptySet())
    private val scope2 = GrantableUserScope("scope2", publishedIn = emptySet())

    private fun mockSession(clientId: String = "test-client"): OnGoingInteractiveFlowSession {
        val session = mockSessionWithoutUser(clientId)
        every { session.userId } returns UUID.randomUUID()
        return session
    }

    /** A session whose user is never read, because nothing gets as far as calling a webhook with it. */
    private fun mockSessionWithoutUser(clientId: String = "test-client"): OnGoingInteractiveFlowSession {
        val session = mockk<OnGoingInteractiveFlowSession>()
        coEvery { authorizationManager.fetchOAuth2(session) } returns InteractiveFlowSessionTypeOAuth2Authorize(
            sessionId = UUID.randomUUID(),
            clientId = clientId,
            redirectUri = "https://example.com/callback",
            requestedScopes = emptyList()
        )
        return session
    }

    private fun mockClient(
        id: String = "test-client",
        receivers: List<Receiver> = emptyList(),
        onFailure: AuthorizationWebhookOnFailure = AuthorizationWebhookOnFailure.DENY_ALL,
        allowedScopes: Set<EnabledScope>? = null
    ): Client {
        return Client(
            id = id,
            secret = "secret",
            audience = Audience(id = "test-audience", tokenAudience = "test-audience"),
            allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
            authorizationFlow = null,
            receivers = receivers,
            authorizationWebhookOnFailure = onFailure,
            allowedScopes = allowedScopes
        )
    }

    private val receiver = Receiver(
        id = "backend",
        authorization = ReceiverAuthorization(
            url = URI.create("https://example.com/webhook"),
            secret = "test-secret"
        )
    )

    @Test
    fun `applyAuthorizationWebhookScopeGranting - returns empty result when no webhook configured`() = runTest {
        val session = mockSessionWithoutUser()
        val client = mockClient()
        coEvery { clientManager.findClientById("test-client") } returns client

        val result = manager.applyAuthorizationWebhookScopeGranting(
            session, listOf(scope1, scope2), emptyList()
        )

        assertTrue(result.grantedScopes.isEmpty())
        assertTrue(result.declinedScopes.isEmpty())
    }

    @Test
    fun `applyAuthorizationWebhookScopeGranting - grants and denies scopes based on webhook response`() = runTest {
        val session = mockSession()
        val client = mockClient(receivers = listOf(receiver))
        coEvery { clientManager.findClientById("test-client") } returns client
        coEvery {
            authorizationWebhookClient.callWebhook(any(), any<AuthorizationWebhookRequest>())
        } returns AuthorizationWebhookResult.Success(
            AuthorizationWebhookResponse(
                scopes = mapOf("scope1" to "grant", "scope2" to "deny")
            )
        )

        val result = manager.applyAuthorizationWebhookScopeGranting(
            session, listOf(scope1, scope2), emptyList()
        )

        assertEquals(listOf(scope1), result.grantedScopes)
        assertEquals(listOf(scope2), result.declinedScopes)
    }

    @Test
    fun `applyAuthorizationWebhookScopeGranting - unspecified scopes in response default to deny`() = runTest {
        val session = mockSession()
        val client = mockClient(receivers = listOf(receiver))
        coEvery { clientManager.findClientById("test-client") } returns client
        coEvery {
            authorizationWebhookClient.callWebhook(any(), any<AuthorizationWebhookRequest>())
        } returns AuthorizationWebhookResult.Success(
            AuthorizationWebhookResponse(
                scopes = mapOf("scope1" to "grant")
            )
        )

        val result = manager.applyAuthorizationWebhookScopeGranting(
            session, listOf(scope1, scope2), emptyList()
        )

        assertEquals(listOf(scope1), result.grantedScopes)
        assertEquals(listOf(scope2), result.declinedScopes)
    }

    @Test
    fun `applyAuthorizationWebhookScopeGranting - declines all scopes on failure when onFailure is DENY_ALL`() =
        runTest {
            val session = mockSession()
            val client = mockClient(
                receivers = listOf(receiver), onFailure = AuthorizationWebhookOnFailure.DENY_ALL
            )
            coEvery { clientManager.findClientById("test-client") } returns client
            coEvery {
                authorizationWebhookClient.callWebhook(any(), any<AuthorizationWebhookRequest>())
            } returns AuthorizationWebhookResult.Failure(message = "Connection refused")

            val result = manager.applyAuthorizationWebhookScopeGranting(
                session, listOf(scope1, scope2), emptyList()
            )

            assertTrue(result.grantedScopes.isEmpty())
            assertEquals(listOf(scope1, scope2), result.declinedScopes)
            assertTrue(conditionMonitor.isDegraded(Condition.Receiver("backend")))
        }

    @Test
    fun `applyAuthorizationWebhookScopeGranting - Degrades the receiver's condition on a 4xx`() = runTest {
        val session = mockSession()
        coEvery { clientManager.findClientById("test-client") } returns mockClient(
            receivers = listOf(receiver), onFailure = AuthorizationWebhookOnFailure.DENY_ALL
        )
        coEvery {
            authorizationWebhookClient.callWebhook(any(), any<AuthorizationWebhookRequest>())
        } returns AuthorizationWebhookResult.Failure(
            message = "Unauthorized",
            cause = HttpClientResponseException("Unauthorized", HttpResponse.unauthorized<Any>())
        )

        manager.applyAuthorizationWebhookScopeGranting(session, listOf(scope1), emptyList())

        assertTrue(conditionMonitor.isDegraded(Condition.Receiver("backend")))
    }

    @Test
    fun `applyAuthorizationWebhookScopeGranting - Follows onFailure without calling a webhook whose breaker is open`() =
        runTest {
            val session = mockSession()
            coEvery { clientManager.findClientById("test-client") } returns mockClient(
                receivers = listOf(receiver), onFailure = AuthorizationWebhookOnFailure.DENY_ALL
            )
            coEvery {
                authorizationWebhookClient.callWebhook(any(), any<AuthorizationWebhookRequest>())
            } returns AuthorizationWebhookResult.Failure(message = "Service Unavailable")
            repeat(CircuitBreakersConfig.SHIPPED.receivers.failureThreshold) {
                manager.applyAuthorizationWebhookScopeGranting(session, listOf(scope1), emptyList())
            }

            val result = manager.applyAuthorizationWebhookScopeGranting(session, listOf(scope1), emptyList())

            assertEquals(listOf(scope1), result.declinedScopes)
            coVerify(exactly = CircuitBreakersConfig.SHIPPED.receivers.failureThreshold) {
                authorizationWebhookClient.callWebhook(any(), any<AuthorizationWebhookRequest>())
            }
        }

    @Test
    @Suppress("MaxLineLength")
    fun `applyAuthorizationWebhookScopeGranting - returns empty result on failure when onFailure is FALLBACK_TO_RULES`() =
        runTest {
            val session = mockSession()
            val client = mockClient(
                receivers = listOf(receiver), onFailure = AuthorizationWebhookOnFailure.FALLBACK_TO_RULES
            )
            coEvery { clientManager.findClientById("test-client") } returns client
            coEvery {
                authorizationWebhookClient.callWebhook(any(), any<AuthorizationWebhookRequest>())
            } returns AuthorizationWebhookResult.Failure(message = "Connection refused")

            val result = manager.applyAuthorizationWebhookScopeGranting(
                session, listOf(scope1, scope2), emptyList()
            )

            assertTrue(result.grantedScopes.isEmpty())
            assertTrue(result.declinedScopes.isEmpty())
            assertTrue(conditionMonitor.isDegraded(Condition.Receiver("backend")))
        }

    @Test
    fun `applyAuthorizationWebhookScopeGranting - grants additional scopes within allowed-scopes`() = runTest {
        val extraScope = GrantableUserScope("extra-scope", publishedIn = emptySet())
        val session = mockSession()
        val client = mockClient(
            receivers = listOf(receiver),
            allowedScopes = setOf(scope1, scope2, extraScope)
        )
        coEvery { clientManager.findClientById("test-client") } returns client
        coEvery { scopeManager.find("extra-scope") } returns extraScope
        coEvery {
            authorizationWebhookClient.callWebhook(any(), any<AuthorizationWebhookRequest>())
        } returns AuthorizationWebhookResult.Success(
            AuthorizationWebhookResponse(
                scopes = mapOf("scope1" to "grant", "extra-scope" to "grant")
            )
        )

        val result = manager.applyAuthorizationWebhookScopeGranting(
            session, listOf(scope1), emptyList()
        )

        assertEquals(listOf(scope1, extraScope), result.grantedScopes)
    }

    @Test
    fun `applyAuthorizationWebhookScopeGranting - does not grant scopes outside allowed-scopes`() = runTest {
        val extraScope = GrantableUserScope("extra-scope", publishedIn = emptySet())
        val session = mockSession()
        val client = mockClient(
            receivers = listOf(receiver),
            allowedScopes = setOf(scope1)
        )
        coEvery { clientManager.findClientById("test-client") } returns client
        coEvery { scopeManager.find("extra-scope") } returns extraScope
        coEvery {
            authorizationWebhookClient.callWebhook(any(), any<AuthorizationWebhookRequest>())
        } returns AuthorizationWebhookResult.Success(
            AuthorizationWebhookResponse(
                scopes = mapOf("scope1" to "grant", "extra-scope" to "grant")
            )
        )

        val result = manager.applyAuthorizationWebhookScopeGranting(
            session, listOf(scope1), emptyList()
        )

        assertEquals(listOf(scope1), result.grantedScopes)
    }

    @ParameterizedTest
    @ValueSource(strings = [BuiltInGrantableScopeId.OPENID, BuiltInGrantableScopeId.OFFLINE_ACCESS])
    fun `applyAuthorizationWebhookScopeGranting - does not grant an auto-granted scope beyond the requested scopes`(
        autoGrantedScopeId: String
    ) = runTest {
        val autoGrantedScope = GrantableUserScope(autoGrantedScopeId, publishedIn = emptySet())
        val session = mockSession()
        val client = mockClient(receivers = listOf(receiver))
        coEvery { clientManager.findClientById("test-client") } returns client
        coEvery { scopeManager.find(autoGrantedScopeId) } returns autoGrantedScope
        coEvery {
            authorizationWebhookClient.callWebhook(any(), any<AuthorizationWebhookRequest>())
        } returns AuthorizationWebhookResult.Success(
            AuthorizationWebhookResponse(
                scopes = mapOf("scope1" to "grant", autoGrantedScopeId to "grant")
            )
        )

        val result = manager.applyAuthorizationWebhookScopeGranting(
            session, listOf(scope1), emptyList()
        )

        assertEquals(listOf(scope1), result.grantedScopes)
    }

    @Test
    fun `applyAuthorizationWebhookScopeGranting - Opens one breaker for the clients sharing a receiver`() =
        runTest {
            val sessionA = mockSession(clientId = "app-a")
            val sessionB = mockSession(clientId = "app-b")
            coEvery { clientManager.findClientById("app-a") } returns mockClient(
                id = "app-a", receivers = listOf(receiver)
            )
            coEvery { clientManager.findClientById("app-b") } returns mockClient(
                id = "app-b", receivers = listOf(receiver)
            )
            coEvery {
                authorizationWebhookClient.callWebhook(receiver.authorization!!, any<AuthorizationWebhookRequest>())
            } returns AuthorizationWebhookResult.Failure(message = "Service Unavailable")
            val failureThreshold = CircuitBreakersConfig.SHIPPED.receivers.failureThreshold
            repeat(failureThreshold) { index ->
                val session = if (index % 2 == 0) sessionA else sessionB
                manager.applyAuthorizationWebhookScopeGranting(session, listOf(scope1), emptyList())
            }

            manager.applyAuthorizationWebhookScopeGranting(sessionA, listOf(scope1), emptyList())
            manager.applyAuthorizationWebhookScopeGranting(sessionB, listOf(scope1), emptyList())

            coVerify(exactly = failureThreshold) {
                authorizationWebhookClient.callWebhook(receiver.authorization!!, any<AuthorizationWebhookRequest>())
            }
        }
}
