package com.sympauthy.business.scope.granting.manager

import com.sympauthy.business.audience.model.Audience
import com.sympauthy.business.client.manager.ClientManager
import com.sympauthy.business.client.model.AuthorizationWebhook
import com.sympauthy.business.client.model.AuthorizationWebhookOnFailure
import com.sympauthy.business.client.model.Client
import com.sympauthy.business.client.model.GrantType
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.type.oauth2authorize.manager.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.flow.type.oauth2authorize.model.InteractiveFlowSessionTypeOAuth2Authorize
import com.sympauthy.business.scope.manager.ScopeManager
import com.sympauthy.business.scope.model.EnabledScope
import com.sympauthy.business.scope.model.GrantableUserScope
import com.sympauthy.client.authorization.webhook.AuthorizationWebhookClient
import com.sympauthy.client.authorization.webhook.model.AuthorizationWebhookRequest
import com.sympauthy.client.authorization.webhook.model.AuthorizationWebhookResponse
import com.sympauthy.client.authorization.webhook.model.AuthorizationWebhookResult
import com.sympauthy.config.model.CircuitBreakersConfig
import com.sympauthy.config.model.ClientsConfig
import com.sympauthy.config.model.DisabledClientsConfig
import com.sympauthy.config.model.EnabledClientsConfig
import com.sympauthy.platform.monitoring.manager.ConditionMonitor
import com.sympauthy.platform.monitoring.manager.RemoteCallMonitor
import com.sympauthy.platform.monitoring.model.Condition
import io.micronaut.http.HttpResponse
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.opentelemetry.api.OpenTelemetry
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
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

    var clientsConfig: ClientsConfig = EnabledClientsConfig(emptyList())

    @BeforeEach
    fun setUp() {
        conditionMonitor = ConditionMonitor()
        manager = AuthorizationWebhookUserScopeGrantingManager(
            clientManagerProvider = { clientManager },
            scopeManager = scopeManager,
            authorizationWebhookClient = authorizationWebhookClient,
            authorizationManager = authorizationManager,
            remoteCallMonitor = RemoteCallMonitor(conditionMonitor, OpenTelemetry.noop()),
            uncheckedClientsConfig = flow { emit(clientsConfig) }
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
        authorizationWebhook: AuthorizationWebhook? = null,
        allowedScopes: Set<EnabledScope>? = null
    ): Client {
        return Client(
            id = id,
            secret = "secret",
            audience = Audience(id = "test-audience", tokenAudience = "test-audience"),
            allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
            authorizationFlow = null,
            authorizationWebhook = authorizationWebhook,
            allowedScopes = allowedScopes
        )
    }

    private fun mockWebhookConfig(
        onFailure: AuthorizationWebhookOnFailure = AuthorizationWebhookOnFailure.DENY_ALL
    ): AuthorizationWebhook {
        return AuthorizationWebhook(
            url = URI.create("https://example.com/webhook"),
            secret = "test-secret",
            onFailure = onFailure,
        )
    }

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
        val client = mockClient(authorizationWebhook = mockWebhookConfig())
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
        val client = mockClient(authorizationWebhook = mockWebhookConfig())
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
                authorizationWebhook = mockWebhookConfig(onFailure = AuthorizationWebhookOnFailure.DENY_ALL)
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
            assertTrue(conditionMonitor.isDegraded(Condition.AuthorizationWebhook("test-client")))
        }

    @Test
    fun `applyAuthorizationWebhookScopeGranting - Degrades the webhook's condition on a 4xx`() = runTest {
        val session = mockSession()
        coEvery { clientManager.findClientById("test-client") } returns mockClient(
            authorizationWebhook = mockWebhookConfig(onFailure = AuthorizationWebhookOnFailure.DENY_ALL)
        )
        coEvery {
            authorizationWebhookClient.callWebhook(any(), any<AuthorizationWebhookRequest>())
        } returns AuthorizationWebhookResult.Failure(
            message = "Unauthorized",
            cause = HttpClientResponseException("Unauthorized", HttpResponse.unauthorized<Any>())
        )

        manager.applyAuthorizationWebhookScopeGranting(session, listOf(scope1), emptyList())

        assertTrue(conditionMonitor.isDegraded(Condition.AuthorizationWebhook("test-client")))
    }

    @Test
    fun `applyAuthorizationWebhookScopeGranting - Follows onFailure without calling a webhook whose breaker is open`() =
        runTest {
            val session = mockSession()
            coEvery { clientManager.findClientById("test-client") } returns mockClient(
                authorizationWebhook = mockWebhookConfig(onFailure = AuthorizationWebhookOnFailure.DENY_ALL)
            )
            coEvery {
                authorizationWebhookClient.callWebhook(any(), any<AuthorizationWebhookRequest>())
            } returns AuthorizationWebhookResult.Failure(message = "Service Unavailable")
            repeat(CircuitBreakersConfig.SHIPPED.authorizationWebhooks.failureThreshold) {
                manager.applyAuthorizationWebhookScopeGranting(session, listOf(scope1), emptyList())
            }

            val result = manager.applyAuthorizationWebhookScopeGranting(session, listOf(scope1), emptyList())

            assertEquals(listOf(scope1), result.declinedScopes)
            coVerify(exactly = CircuitBreakersConfig.SHIPPED.authorizationWebhooks.failureThreshold) {
                authorizationWebhookClient.callWebhook(any(), any<AuthorizationWebhookRequest>())
            }
        }

    @Test
    @Suppress("MaxLineLength")
    fun `applyAuthorizationWebhookScopeGranting - returns empty result on failure when onFailure is FALLBACK_TO_RULES`() =
        runTest {
            val session = mockSession()
            val client = mockClient(
                authorizationWebhook = mockWebhookConfig(onFailure = AuthorizationWebhookOnFailure.FALLBACK_TO_RULES)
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
            assertTrue(conditionMonitor.isDegraded(Condition.AuthorizationWebhook("test-client")))
        }

    @Test
    fun `applyAuthorizationWebhookScopeGranting - grants additional scopes within allowed-scopes`() = runTest {
        val extraScope = GrantableUserScope("extra-scope", publishedIn = emptySet())
        val session = mockSession()
        val client = mockClient(
            authorizationWebhook = mockWebhookConfig(),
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
            authorizationWebhook = mockWebhookConfig(),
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

    @Test
    fun `listDeclared - Lists the webhook of every client giving one`() = runTest {
        clientsConfig = EnabledClientsConfig(
            listOf(mockClient(id = "with", authorizationWebhook = mockWebhookConfig()), mockClient(id = "without"))
        )

        assertEquals(listOf(Condition.AuthorizationWebhook("with")), manager.listDeclared())
    }

    @Test
    fun `listDeclared - Lists none where the clients configuration is invalid`() = runTest {
        clientsConfig = DisabledClientsConfig(emptyList())

        assertEquals(emptyList(), manager.listDeclared())
    }
}
