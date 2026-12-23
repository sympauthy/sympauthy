package com.sympauthy.business.scope.granting

import com.sympauthy.business.claim.CollectedClaim
import com.sympauthy.business.client.Client
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2Authorize
import com.sympauthy.business.scope.BuiltInGrantableScopeId
import com.sympauthy.business.scope.EnabledScope
import com.sympauthy.business.scope.GrantableUserScope
import com.sympauthy.business.scope.ScopeManager
import com.sympauthy.business.token.RefreshTokenGenerator
import com.sympauthy.config.features.EnabledFeaturesConfig
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.util.*
import kotlin.test.assertEquals

@ExtendWith(MockKExtension::class)
class UserScopeGrantingManagerTest {

    @MockK
    lateinit var scopeManager: ScopeManager

    @MockK
    lateinit var refreshTokenGenerator: RefreshTokenGenerator

    @MockK
    lateinit var authorizationWebhookScopeGrantingManager: AuthorizationWebhookUserScopeGrantingManager

    @MockK
    lateinit var scopeGrantingRuleManager: ScopeGrantingRuleManager

    @MockK
    lateinit var featuresConfig: EnabledFeaturesConfig

    @SpyK
    @InjectMockKs
    lateinit var scopeGrantingManager: UserScopeGrantingManager

    @Test
    fun `grantScopes - apply methods returned by getScopeGrantingMethods`() = runBlocking {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val oauth2 = InteractiveFlowSessionTypeOAuth2Authorize(
            sessionId = UUID.randomUUID(),
            clientId = "test-client",
            redirectUri = "https://example.com/callback",
            requestedScopes = listOf("grantedScope1", "declinedScope1", "declinedScope2")
        )

        val grantedScope1 = GrantableUserScope("grantedScope1", publishedIn = emptySet())
        val declinedScope1 = GrantableUserScope("declinedScope1", publishedIn = emptySet())
        val declinedScope2 = GrantableUserScope("declinedScope2", publishedIn = emptySet())

        coEvery { scopeManager.findOrThrow("grantedScope1") } returns grantedScope1
        coEvery { scopeManager.findOrThrow("declinedScope1") } returns declinedScope1
        coEvery { scopeManager.findOrThrow("declinedScope2") } returns declinedScope2

        val method1: suspend (
            session: InteractiveFlowSession,
            requestedScopes: List<EnabledScope>,
            collectedClaims: List<CollectedClaim>
        ) -> ScopeGrantingMethodResult =
            { _, _, _ ->
                ScopeGrantingMethodResult(
                    grantedScopes = listOf(grantedScope1),
                    declinedScopes = listOf(declinedScope1)
                )
            }
        val declineAllMethod: suspend (
            session: InteractiveFlowSession,
            requestedScopes: List<EnabledScope>,
            collectedClaims: List<CollectedClaim>
        ) -> ScopeGrantingMethodResult =
            { _, requestedScopes, _ ->
                ScopeGrantingMethodResult(
                    grantedScopes = emptyList(),
                    declinedScopes = requestedScopes
                )
            }

        every { scopeGrantingManager.getScopeGrantingMethods() } returns listOf(method1, declineAllMethod)

        val result = scopeGrantingManager.grantScopes(
            session = session,
            oauth2 = oauth2,
            client = mockk(),
            audienceClaims = emptyList()
        )

        assertEquals(listOf(grantedScope1, declinedScope1, declinedScope2), result.requestedScopes)
        assertEquals(listOf(grantedScope1), result.grantedScopes)
        assertEquals(listOf(declinedScope1, declinedScope2), result.declinedScopes)
    }

    private val offlineAccess = GrantableUserScope(BuiltInGrantableScopeId.OFFLINE_ACCESS, publishedIn = emptySet())

    /** Grant an authorization of [client] asking for `offline_access` alone, through methods deciding nothing. */
    private suspend fun grantOfflineAccess(client: Client): UserGrantScopesResult {
        val oauth2 = InteractiveFlowSessionTypeOAuth2Authorize(
            sessionId = UUID.randomUUID(),
            clientId = "test-client",
            redirectUri = "https://example.com/callback",
            requestedScopes = listOf(BuiltInGrantableScopeId.OFFLINE_ACCESS)
        )
        val handedToMethods = mutableListOf<List<EnabledScope>>()
        val method: suspend (
            session: InteractiveFlowSession,
            requestedScopes: List<EnabledScope>,
            collectedClaims: List<CollectedClaim>
        ) -> ScopeGrantingMethodResult = { _, requestedScopes, _ ->
            handedToMethods.add(requestedScopes)
            ScopeGrantingMethodResult(source = GrantedBy.RULE)
        }
        coEvery { scopeManager.findOrThrow(BuiltInGrantableScopeId.OFFLINE_ACCESS) } returns offlineAccess
        every { scopeGrantingManager.getScopeGrantingMethods() } returns listOf(method)

        val result = scopeGrantingManager.grantScopes(mockk(), oauth2, client, emptyList())

        assertEquals(listOf(emptyList<EnabledScope>()), handedToMethods)
        return result
    }

    @Test
    fun `grantScopes - Grant offline_access on the request alone where the client can be issued a refresh token`() =
        runBlocking {
            val client = mockk<Client>()
            every { refreshTokenGenerator.canIssueRefreshToken(client) } returns true

            val result = grantOfflineAccess(client)

            assertEquals(listOf(offlineAccess), result.grantedScopes)
            assertTrue(result.declinedScopes.isEmpty())
            assertEquals(GrantedBy.AUTO, result.grantedBy)
        }

    @Test
    fun `grantScopes - Decline offline_access where the client cannot be issued a refresh token`() = runBlocking {
        val client = mockk<Client>()
        every { refreshTokenGenerator.canIssueRefreshToken(client) } returns false

        val result = grantOfflineAccess(client)

        assertTrue(result.grantedScopes.isEmpty())
        assertEquals(listOf(offlineAccess), result.declinedScopes)
    }

    /**
     * Grant an authorization asking for [requestedScopeIds] through one method granting `scope1` and
     * [autoGrantedScopeId] whatever it is handed.
     */
    private suspend fun grantThroughMethodGrantingAutoGrantedScope(
        autoGrantedScopeId: String,
        requestedScopeIds: List<String>
    ): UserGrantScopesResult {
        val scope1 = GrantableUserScope("scope1", publishedIn = emptySet())
        val autoGrantedScope = GrantableUserScope(autoGrantedScopeId, publishedIn = emptySet())
        val oauth2 = InteractiveFlowSessionTypeOAuth2Authorize(
            sessionId = UUID.randomUUID(),
            clientId = "test-client",
            redirectUri = "https://example.com/callback",
            requestedScopes = requestedScopeIds
        )
        val method: suspend (
            session: InteractiveFlowSession,
            requestedScopes: List<EnabledScope>,
            collectedClaims: List<CollectedClaim>
        ) -> ScopeGrantingMethodResult = { _, _, _ ->
            ScopeGrantingMethodResult(source = GrantedBy.WEBHOOK, grantedScopes = listOf(scope1, autoGrantedScope))
        }
        val client = mockk<Client>()
        coEvery { scopeManager.findOrThrow("scope1") } returns scope1
        if (autoGrantedScopeId in requestedScopeIds) {
            coEvery { scopeManager.findOrThrow(autoGrantedScopeId) } returns autoGrantedScope
            if (autoGrantedScopeId == BuiltInGrantableScopeId.OFFLINE_ACCESS) {
                every { refreshTokenGenerator.canIssueRefreshToken(client) } returns true
            }
        }
        every { scopeGrantingManager.getScopeGrantingMethods() } returns listOf(method)

        return scopeGrantingManager.grantScopes(mockk(), oauth2, client, emptyList())
    }

    @ParameterizedTest
    @ValueSource(strings = [BuiltInGrantableScopeId.OPENID, BuiltInGrantableScopeId.OFFLINE_ACCESS])
    fun `grantScopes - Keep out an auto-granted scope a method grants beyond the request`(
        autoGrantedScopeId: String
    ) = runBlocking {
        val result = grantThroughMethodGrantingAutoGrantedScope(autoGrantedScopeId, listOf("scope1"))

        assertEquals(listOf("scope1"), result.grantedScopes.map { it.scope })
    }

    @ParameterizedTest
    @ValueSource(strings = [BuiltInGrantableScopeId.OPENID, BuiltInGrantableScopeId.OFFLINE_ACCESS])
    fun `grantScopes - Grant a requested auto-granted scope once when a method grants it again`(
        autoGrantedScopeId: String
    ) = runBlocking {
        val result = grantThroughMethodGrantingAutoGrantedScope(
            autoGrantedScopeId,
            requestedScopeIds = listOf(autoGrantedScopeId, "scope1")
        )

        assertEquals(listOf(autoGrantedScopeId, "scope1"), result.grantedScopes.map { it.scope })
    }

    @Test
    fun `getUnhandledRequestedScopes - Return the requested scopes no result granted nor declined`() {
        val grantedScope = mockk<EnabledScope>()
        val declinedScope = mockk<EnabledScope>()
        val unhandledScope = mockk<EnabledScope>()

        val result = ScopeGrantingMethodResult(
            grantedScopes = listOf(grantedScope),
            declinedScopes = listOf(declinedScope)
        )

        val scopes = scopeGrantingManager.getUnhandledRequestedScopes(
            requestedScopes = listOf(grantedScope, declinedScope, unhandledScope),
            results = listOf(result)
        )
        assertEquals(listOf(unhandledScope), scopes)
    }

    @Test
    fun `applyDefaultBehavior - decline all requested scopes when grantUnhandledScopes is disabled`() = runBlocking {
        val scope = mockk<EnabledScope>()
        every { featuresConfig.grantUnhandledScopes } returns false

        val result = scopeGrantingManager.applyDefaultBehavior(
            session = mockk(),
            requestedScopes = listOf(scope),
        )

        assertTrue(result.grantedScopes.isEmpty())
        assertEquals(listOf(scope), result.declinedScopes)
    }

    @Test
    fun `applyDefaultBehavior - grant all requested scopes when grantUnhandledScopes is enabled`() = runBlocking {
        val scope = mockk<EnabledScope>()
        every { featuresConfig.grantUnhandledScopes } returns true

        val result = scopeGrantingManager.applyDefaultBehavior(
            session = mockk(),
            requestedScopes = listOf(scope),
        )

        assertEquals(listOf(scope), result.grantedScopes)
        assertTrue(result.declinedScopes.isEmpty())
    }

    @Test
    fun `UserGrantScopesResult - grantedScopes - List all scopes granted in result of different methods`() {
        val grantedScope1 = mockk<EnabledScope>()
        val grantedScope2 = mockk<EnabledScope>()
        val grantedScope3 = mockk<EnabledScope>()

        val result1 = ScopeGrantingMethodResult(
            grantedScopes = listOf(grantedScope1),
        )
        val result2 = ScopeGrantingMethodResult(
            grantedScopes = listOf(grantedScope2, grantedScope3),
        )
        val result3 = ScopeGrantingMethodResult()

        val result = UserGrantScopesResult(
            requestedScopes = emptyList(),
            results = listOf(result1, result2, result3)
        )
        assertEquals(listOf(grantedScope1, grantedScope2, grantedScope3), result.grantedScopes)
    }

    @Test
    fun `UserGrantScopesResult - declineScope - List all scopes declined in result of different methods`() {
        val declinedScope1 = mockk<EnabledScope>()
        val declinedScope2 = mockk<EnabledScope>()
        val declinedScope3 = mockk<EnabledScope>()

        val result1 = ScopeGrantingMethodResult(
            declinedScopes = listOf(declinedScope1),
        )
        val result2 = ScopeGrantingMethodResult(
            declinedScopes = listOf(declinedScope2, declinedScope3),
        )
        val result3 = ScopeGrantingMethodResult()

        val result = UserGrantScopesResult(
            requestedScopes = emptyList(),
            results = listOf(result1, result2, result3)
        )
        assertEquals(listOf(declinedScope1, declinedScope2, declinedScope3), result.declinedScopes)
    }
}
