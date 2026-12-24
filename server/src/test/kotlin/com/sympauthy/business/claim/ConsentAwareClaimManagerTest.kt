package com.sympauthy.business.claim

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.audience.FirstPartyConsent
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientKind
import com.sympauthy.business.flow.CompletedInteractiveFlowSession
import com.sympauthy.business.flow.FailedInteractiveFlowSession
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2Authorize
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.util.*

@ExtendWith(MockKExtension::class)
class ConsentAwareClaimManagerTest {

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager

    @MockK
    lateinit var claimAclManager: ClaimAclManager

    @SpyK
    @InjectMockKs
    lateinit var manager: ConsentAwareClaimManager

    private val audience = Audience(
        id = AUDIENCE,
        tokenAudience = AUDIENCE,
        firstPartyConsent = FirstPartyConsent.AUTOMATIC
    )

    private val client = Client(
        id = "test-client",
        secret = null,
        audience = audience,
        allowedGrantTypes = emptySet(),
        authorizationFlow = null,
        kind = ClientKind.FIRST_PARTY
    )

    private companion object {
        const val AUDIENCE = "test-audience"
    }

    private fun oauth2(consentedScopes: List<String>?) = InteractiveFlowSessionTypeOAuth2Authorize(
        sessionId = UUID.randomUUID(),
        clientId = "test-client",
        redirectUri = "https://example.com/callback",
        requestedScopes = emptyList(),
        consentedScopes = consentedScopes
    )

    @Test
    fun `listClaimsCollectedInFlowWithScopes - Return claims writable by user within consented scopes`() {
        val scope1 = "scope1"

        val claim1 = mockk<EnabledClaim> {
            every { belongsToAudience(AUDIENCE) } returns true
        }
        val claim2 = mockk<EnabledClaim> {
            every { belongsToAudience(AUDIENCE) } returns true
        }
        every { claimAclManager.getFlowDoors(client, listOf(scope1)) } returns mockk {
            every { isCollectedInFlow(claim1) } returns true
            every { isCollectedInFlow(claim2) } returns false
        }

        every { claimManager.listClaimsCollectedInFlow() } returns listOf(claim1, claim2)
        every { claimManager.listIdentifierClaims() } returns emptyList()

        val result = manager.listClaimsCollectedInFlowWithScopes(client, listOf(scope1))

        assertEquals(1, result.size)
        assertSame(claim1, result[0])
    }

    @Test
    fun `listClaimsCollectedInFlowWithScopes - Exclude identifier claims`() {
        val scope1 = "scope1"

        // An identifier claim is dropped before anything asks which audience it is for or whether the user
        // could write it.
        val identifierClaim = mockk<EnabledClaim>()
        val regularClaim = mockk<EnabledClaim> {
            every { belongsToAudience(AUDIENCE) } returns true
        }
        every { claimAclManager.getFlowDoors(client, listOf(scope1)) } returns mockk {
            every { isCollectedInFlow(regularClaim) } returns true
        }

        every { claimManager.listClaimsCollectedInFlow() } returns listOf(identifierClaim, regularClaim)
        every { claimManager.listIdentifierClaims() } returns listOf(identifierClaim)

        val result = manager.listClaimsCollectedInFlowWithScopes(client, listOf(scope1))

        assertEquals(1, result.size)
        assertSame(regularClaim, result[0])
    }

    @Test
    fun `listClaimsCollectedInFlowWithScopes - Return empty when no claims match scopes`() {
        val claim1 = mockk<EnabledClaim> {
            every { belongsToAudience(AUDIENCE) } returns true
        }
        every { claimAclManager.getFlowDoors(client, listOf("unrelated_scope")) } returns mockk {
            every { isCollectedInFlow(claim1) } returns false
        }

        every { claimManager.listClaimsCollectedInFlow() } returns listOf(claim1)
        every { claimManager.listIdentifierClaims() } returns emptyList()

        val result = manager.listClaimsCollectedInFlowWithScopes(client, listOf("unrelated_scope"))

        assertTrue(result.isEmpty())
    }

    @Test
    fun `listClaimsCollectedInFlowBySession - Return empty list for FailedInteractiveFlowSession`() = runTest {
        val session = mockk<FailedInteractiveFlowSession>()

        val result = manager.listClaimsCollectedInFlowBySession(session)

        assertTrue(result.isEmpty())
    }

    @Test
    @Suppress("MaxLineLength")
    fun `listClaimsCollectedInFlowBySession - Return empty list for OnGoingInteractiveFlowSession with no consentedScopes`() =
        runTest {
            val session = mockk<OnGoingInteractiveFlowSession>()
            coEvery { authorizationManager.fetchOAuth2(session) } returns oauth2(consentedScopes = null)

            val result = manager.listClaimsCollectedInFlowBySession(session)

            assertTrue(result.isEmpty())
        }

    @Test
    fun `listClaimsCollectedInFlowBySession - Return claims for OnGoingInteractiveFlowSession with consentedScopes`() =
        runTest {
            val consentedScopes = listOf("scope1")
            val claim1 = mockk<EnabledClaim>()

            val session = mockk<OnGoingInteractiveFlowSession>()
            val oauth2 = oauth2(consentedScopes = consentedScopes)
            coEvery { authorizationManager.fetchOAuth2(session) } returns oauth2
            coEvery { authorizationManager.getClient(oauth2) } returns client

            every { manager.listClaimsCollectedInFlowWithScopes(client, consentedScopes) } returns listOf(claim1)

            val result = manager.listClaimsCollectedInFlowBySession(session)

            assertEquals(1, result.size)
            assertSame(claim1, result[0])
        }

    @Test
    fun `listClaimsCollectedInFlowBySession - Return claims for CompletedInteractiveFlowSession`() = runTest {
        val consentedScopes = listOf("scope1")
        val claim1 = mockk<EnabledClaim>()

        val session = mockk<CompletedInteractiveFlowSession>()
        val oauth2 = oauth2(consentedScopes = consentedScopes)
        coEvery { authorizationManager.fetchOAuth2(session) } returns oauth2
        coEvery { authorizationManager.getClient(oauth2) } returns client

        every { manager.listClaimsCollectedInFlowWithScopes(client, consentedScopes) } returns listOf(claim1)

        val result = manager.listClaimsCollectedInFlowBySession(session)

        assertEquals(1, result.size)
        assertSame(claim1, result[0])
    }
}
