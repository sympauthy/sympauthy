package com.sympauthy.business.flow.step.claims

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.audience.FirstPartyConsent
import com.sympauthy.business.claim.CollectedClaim
import com.sympauthy.business.claim.CollectedClaimUpdate
import com.sympauthy.business.claim.ConsentAwareClaimManager
import com.sympauthy.business.claim.ConsentAwareCollectedClaimManager
import com.sympauthy.business.claim.EnabledClaim
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientKind
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.mfa.InteractiveFlowSessionMfaManager
import com.sympauthy.business.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2Authorize
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.flow.type.oauth2authorize.SessionInvitationClaims
import com.sympauthy.business.invitation.ProposedClaim
import com.sympauthy.business.user.User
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

    @Test
    fun `listMissingClaims - Name the identifier and required claims missing from the claims handed`() = runTest {
        val oauth2 = oauth2Of()
        val collectedInFlow = listOf(mockk<CollectedClaim>())
        val email = mockk<EnabledClaim>()
        every {
            consentAwareCollectedClaimManager.listMissingIdentifierAndRequiredClaimsInFlow(
                collectedInFlow, client, CONSENTED_SCOPES
            )
        } returns listOf(email)

        assertEquals(listOf(email), manager.listMissingClaims(session, oauth2, client, collectedInFlow))
    }

    @Test
    fun `listMissingClaims - Name none once every claim is collected on an authorization with no invitation`() =
        runTest {
            val oauth2 = oauth2Of()
            stubMissingIdentifierAndRequiredClaims(emptyList())

            assertTrue(manager.listMissingClaims(session, oauth2, client, emptyList()).isEmpty())
            coVerify(exactly = 0) { authorizationManager.listInvitationClaims(any(), any(), any()) }
        }

    @Test
    fun `listMissingClaims - Name a proposed claim not answered yet, after the identifier and required ones`() =
        runTest {
            val oauth2 = oauth2Of(invitationId = UUID.randomUUID())
            val email = mockk<EnabledClaim>()
            val givenName = mockk<EnabledClaim>()
            stubMissingIdentifierAndRequiredClaims(listOf(email))
            stubProposedClaims(oauth2, listOf(email, givenName), proposedClaims = listOf(givenName))

            assertEquals(listOf(email, givenName), manager.listMissingClaims(session, oauth2, client, emptyList()))
        }

    @Test
    fun `listMissingClaims - Name once a claim both required and proposed`() = runTest {
        val oauth2 = oauth2Of(invitationId = UUID.randomUUID())
        val givenName = mockk<EnabledClaim>()
        stubMissingIdentifierAndRequiredClaims(listOf(givenName))
        stubProposedClaims(oauth2, listOf(givenName), proposedClaims = listOf(givenName))

        assertEquals(listOf(givenName), manager.listMissingClaims(session, oauth2, client, emptyList()))
    }

    @Test
    fun `listMissingClaims - Name none once every proposed claim is answered`() = runTest {
        val oauth2 = oauth2Of(invitationId = UUID.randomUUID())
        val givenName = mockk<EnabledClaim>()
        stubMissingIdentifierAndRequiredClaims(emptyList())
        stubProposedClaims(oauth2, listOf(givenName), proposedClaims = emptyList())

        assertTrue(manager.listMissingClaims(session, oauth2, client, emptyList()).isEmpty())
    }

    @Test
    fun `listCollectableClaims - List the claims the claims page collects`() = runTest {
        val claims = listOf(mockk<EnabledClaim>())
        coEvery { mfaManager.isMfaPending(session) } returns false
        coEvery { consentAwareClaimManager.listClaimsCollectedInFlowBySession(session) } returns claims

        assertEquals(claims, manager.listCollectableClaims(session))
    }

    @Test
    fun `listCollectableClaims - List none while the second factor is still to be passed`() = runTest {
        coEvery { mfaManager.isMfaPending(session) } returns true

        assertTrue(manager.listCollectableClaims(session).isEmpty())
        coVerify(exactly = 0) { consentAwareClaimManager.listClaimsCollectedInFlowBySession(any()) }
    }

    @Test
    fun `listInvitationClaims - Answer what the invitation does to the claims the page collects`() = runTest {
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
    fun `collectClaims - Write the updates built against the invitation through the flow's door of each claim`() =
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
    fun `collectClaims - Read and write nothing while the second factor is still to be passed`() = runTest {
        coEvery { mfaManager.isMfaPending(session) } returns true
        var built = false

        assertSame(session, manager.collectClaims(session, mockk()) { built = true; listOf(mockk()) })

        assertFalse(built)
        coVerify(exactly = 0) { authorizationManager.fetchOAuth2(any()) }
        coVerify(exactly = 0) { consentAwareCollectedClaimManager.updateInFlow(any(), any(), any(), any()) }
    }

    private fun stubMissingIdentifierAndRequiredClaims(missingClaims: List<EnabledClaim>) {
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
        audience = Audience(
            id = "test-audience",
            tokenAudience = "test-audience",
            firstPartyConsent = FirstPartyConsent.AUTOMATIC
        ),
        allowedGrantTypes = emptySet(),
        authorizationFlow = null,
        kind = ClientKind.FIRST_PARTY
    )

    private companion object {
        val CONSENTED_SCOPES = listOf("openid", "profile")
    }
}
