package com.sympauthy.business.flow.step.claims.manager

import com.sympauthy.business.audience.model.Audience
import com.sympauthy.business.claim.manager.ConsentAwareClaimManager
import com.sympauthy.business.claim.manager.ConsentAwareCollectedClaimManager
import com.sympauthy.business.claim.model.CollectedClaim
import com.sympauthy.business.claim.model.CollectedClaimUpdate
import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.client.model.Client
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.mfa.manager.InteractiveFlowSessionMfaManager
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.type.oauth2authorize.manager.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.flow.type.oauth2authorize.model.InteractiveFlowSessionTypeOAuth2Authorize
import com.sympauthy.business.flow.type.oauth2authorize.model.SessionInvitationClaims
import com.sympauthy.business.invitation.model.ProposedClaim
import com.sympauthy.business.user.model.User
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.util.*

@ExtendWith(MockKExtension::class)
class ClaimsInteractiveFlowStepManagerTest {

    @MockK
    lateinit var authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager

    @MockK
    lateinit var consentAwareClaimManager: ConsentAwareClaimManager

    @MockK
    lateinit var consentAwareCollectedClaimManager: ConsentAwareCollectedClaimManager

    @MockK
    lateinit var mfaManager: InteractiveFlowSessionMfaManager

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @InjectMockKs
    lateinit var manager: ClaimsInteractiveFlowStepManager

    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val userId = UUID.randomUUID()

    @Test
    fun `listMissingClaims - Names the identifier and required claims missing from the flow's own read`() = runTest {
        // The client's half of the ACL is left unstubbed, and the stub below matches on the exact list the flow's
        // read answered: reaching the assertion proves that list reached it, and that the read which would have
        // dropped a claim disclosed to no client was never made.
        val oauth2 = oauth2Of()
        val collectedInFlow = listOf(mockk<CollectedClaim>())
        val email = mockk<EnabledClaim>()
        stubCollectedInFlow(oauth2, collectedInFlow)
        every {
            consentAwareCollectedClaimManager.listMissingIdentifierAndRequiredClaimsInFlow(
                collectedInFlow, client, CONSENTED_SCOPES
            )
        } returns listOf(email)

        assertEquals(listOf(email), manager.listMissingClaims(session, userId, oauth2))
    }

    @Test
    fun `listMissingClaims - Names none once every claim is collected on an authorization with no invitation`() =
        runTest {
            val oauth2 = oauth2Of()
            stubMissingIdentifierAndRequiredClaims(oauth2, emptyList())

            assertTrue(manager.listMissingClaims(session, userId, oauth2).isEmpty())
            coVerify(exactly = 0) { authorizationManager.listInvitationClaims(any(), any(), any()) }
        }

    @Test
    fun `listMissingClaims - Names a proposed claim not answered yet, after the identifier and required ones`() =
        runTest {
            val oauth2 = oauth2Of(invitationId = UUID.randomUUID())
            val email = mockk<EnabledClaim>()
            val givenName = mockk<EnabledClaim>()
            stubMissingIdentifierAndRequiredClaims(oauth2, listOf(email))
            stubProposedClaims(oauth2, listOf(email, givenName), proposedClaims = listOf(givenName))

            assertEquals(listOf(email, givenName), manager.listMissingClaims(session, userId, oauth2))
        }

    @Test
    fun `listMissingClaims - Names once a claim both required and proposed`() = runTest {
        val oauth2 = oauth2Of(invitationId = UUID.randomUUID())
        val givenName = mockk<EnabledClaim>()
        stubMissingIdentifierAndRequiredClaims(oauth2, listOf(givenName))
        stubProposedClaims(oauth2, listOf(givenName), proposedClaims = listOf(givenName))

        assertEquals(listOf(givenName), manager.listMissingClaims(session, userId, oauth2))
    }

    @Test
    fun `listMissingClaims - Names none once every proposed claim is answered`() = runTest {
        val oauth2 = oauth2Of(invitationId = UUID.randomUUID())
        val givenName = mockk<EnabledClaim>()
        stubMissingIdentifierAndRequiredClaims(oauth2, emptyList())
        stubProposedClaims(oauth2, listOf(givenName), proposedClaims = emptyList())

        assertTrue(manager.listMissingClaims(session, userId, oauth2).isEmpty())
    }

    @Test
    fun `listCollectableClaims - Lists the claims the claims page collects`() = runTest {
        val claims = listOf(mockk<EnabledClaim>())
        coEvery { mfaManager.isMfaPending(session) } returns false
        coEvery { consentAwareClaimManager.listClaimsCollectedInFlowBySession(session) } returns claims

        assertEquals(claims, manager.listCollectableClaims(session))
    }

    @Test
    fun `listCollectableClaims - Lists none while the second factor is still to be passed`() = runTest {
        coEvery { mfaManager.isMfaPending(session) } returns true

        assertTrue(manager.listCollectableClaims(session).isEmpty())
        coVerify(exactly = 0) { consentAwareClaimManager.listClaimsCollectedInFlowBySession(any()) }
    }

    @Test
    fun `listInvitationClaims - Answers what the invitation does to the claims the page collects`() = runTest {
        val oauth2 = oauth2Of(invitationId = UUID.randomUUID())
        val claims = listOf(mockk<EnabledClaim>())
        val invitationClaims = SessionInvitationClaims(lockedClaims = emptyList(), proposedClaims = emptyList())
        coEvery { authorizationManager.fetchOAuth2(session) } returns oauth2
        coEvery {
            authorizationManager.listInvitationClaims(session, oauth2, claims)
        } returns invitationClaims

        assertSame(invitationClaims, manager.listInvitationClaims(session, claims))
    }

    @Test
    fun `collectClaims - Writes the updates built against the invitation through the flow's door of each claim`() =
        runTest {
            val user = mockk<User>()
            val updates = listOf(mockk<CollectedClaimUpdate>())
            val oauth2 = oauth2Of()
            val collectableClaims = listOf(mockk<EnabledClaim>())
            val invitationClaims = mockk<SessionInvitationClaims>()
            coEvery { mfaManager.isMfaPending(session) } returns false
            coEvery { authorizationManager.fetchOAuth2(session) } returns oauth2
            coEvery { authorizationManager.getClient(oauth2) } returns client
            every {
                consentAwareClaimManager.listClaimsCollectedInFlowWithScopes(client, CONSENTED_SCOPES)
            } returns collectableClaims
            coEvery {
                authorizationManager.listInvitationClaims(session, oauth2, collectableClaims)
            } returns invitationClaims
            coEvery {
                consentAwareCollectedClaimManager.updateInFlow(user, client, updates, CONSENTED_SCOPES)
            } returns emptyList()
            val submitted = mockk<OnGoingInteractiveFlowSession>()
            coEvery { sessionManager.clearReopenedStep(session, InteractiveFlowStep.CLAIMS) } returns submitted

            val result = manager.collectClaims(session, user) {
                if (it === invitationClaims) updates else emptyList()
            }

            assertSame(submitted, result)
            coVerify(exactly = 1) { authorizationManager.fetchOAuth2(session) }
            coVerify(exactly = 1) { mfaManager.isMfaPending(session) }
            coVerifyOrder {
                consentAwareCollectedClaimManager.updateInFlow(user, client, updates, CONSENTED_SCOPES)
                sessionManager.clearReopenedStep(session, InteractiveFlowStep.CLAIMS)
            }
        }

    @Test
    fun `collectClaims - Reads and writes nothing while the second factor is still to be passed`() = runTest {
        coEvery { mfaManager.isMfaPending(session) } returns true
        var built = false

        assertSame(session, manager.collectClaims(session, mockk()) { built = true; listOf(mockk()) })

        assertFalse(built)
        coVerify(exactly = 0) { authorizationManager.fetchOAuth2(any()) }
        coVerify(exactly = 0) { consentAwareCollectedClaimManager.updateInFlow(any(), any(), any(), any()) }
    }

    private fun stubCollectedInFlow(
        oauth2: InteractiveFlowSessionTypeOAuth2Authorize,
        collectedInFlow: List<CollectedClaim>
    ) {
        coEvery { authorizationManager.getClient(oauth2) } returns client
        coEvery {
            consentAwareCollectedClaimManager.findByUserIdAndCollectedInFlow(userId, client, CONSENTED_SCOPES)
        } returns collectedInFlow
    }

    private fun stubMissingIdentifierAndRequiredClaims(
        oauth2: InteractiveFlowSessionTypeOAuth2Authorize,
        missingClaims: List<EnabledClaim>
    ) {
        stubCollectedInFlow(oauth2, emptyList())
        every {
            consentAwareCollectedClaimManager.listMissingIdentifierAndRequiredClaimsInFlow(
                emptyList(), client, CONSENTED_SCOPES
            )
        } returns missingClaims
    }

    private fun stubProposedClaims(
        oauth2: InteractiveFlowSessionTypeOAuth2Authorize,
        collectableClaims: List<EnabledClaim>,
        proposedClaims: List<EnabledClaim>
    ) {
        every {
            consentAwareClaimManager.listClaimsCollectedInFlowWithScopes(client, CONSENTED_SCOPES)
        } returns collectableClaims
        coEvery {
            authorizationManager.listInvitationClaims(session, oauth2, collectableClaims)
        } returns SessionInvitationClaims(
            lockedClaims = emptyList(),
            proposedClaims = proposedClaims.map { ProposedClaim(claim = it, value = "Jane") }
        )
    }

    private fun oauth2Of(invitationId: UUID? = null) = InteractiveFlowSessionTypeOAuth2Authorize(
        sessionId = UUID.randomUUID(),
        clientId = client.id,
        redirectUri = "https://example.com/callback",
        requestedScopes = CONSENTED_SCOPES,
        consentedScopes = CONSENTED_SCOPES,
        invitationId = invitationId,
    )

    private val client = Client(
        id = "test-client",
        secret = null,
        audience = Audience(id = "test-audience", tokenAudience = "test-audience"),
        allowedGrantTypes = emptySet(),
        authorizationFlow = null
    )

    private companion object {
        val CONSENTED_SCOPES = listOf("openid", "profile")
    }
}
