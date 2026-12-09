package com.sympauthy.business.flow.step.claims

import com.sympauthy.business.claim.CollectedClaim
import com.sympauthy.business.claim.ConsentAwareCollectedClaimManager
import com.sympauthy.business.claim.EnabledClaim
import com.sympauthy.business.client.Client
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.exception.coAssertThrowsBusinessException
import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.FailedInteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowWalkContextOpener
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.PreparedUndo
import com.sympauthy.business.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2Authorize
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.util.*

@ExtendWith(MockKExtension::class)
class ClaimsInteractiveFlowStepHandlerTest {

    @MockK
    lateinit var authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager

    @MockK
    lateinit var claimsManager: ClaimsInteractiveFlowStepManager

    @MockK
    lateinit var consentAwareCollectedClaimManager: ConsentAwareCollectedClaimManager

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    private val walkContextOpener by lazy {
        InteractiveFlowWalkContextOpener(authorizationManager, consentAwareCollectedClaimManager)
    }

    private val handler by lazy {
        ClaimsInteractiveFlowStepHandler(claimsManager, sessionManager, walkContextOpener)
    }

    private val accountId = UUID.randomUUID()
    private val oauth2 = mockk<InteractiveFlowSessionTypeOAuth2Authorize>()
    private val client = mockk<Client>()
    private val collectedClaims = listOf(mockk<CollectedClaim>())

    @Test
    fun `nextPageOrNull - Returns CollectClaims while a claim is missing`() = runTest {
        val session = sessionHoldingAnAccount()
        givenClaimsCollected(session)
        coEvery {
            claimsManager.listMissingClaims(session, oauth2, client, collectedClaims)
        } returns listOf(mockk<EnabledClaim>())

        assertEquals(InteractiveFlowStepPage.CollectClaims, handler.nextPageOrNull(session, walkContextOf(session)))
    }

    @Test
    fun `nextPageOrNull - Returns null once no claim is missing`() = runTest {
        val session = sessionHoldingAnAccount()
        every { session.reopenedStep } returns null
        givenClaimsCollected(session)
        coEvery { claimsManager.listMissingClaims(session, oauth2, client, collectedClaims) } returns emptyList()

        assertNull(handler.nextPageOrNull(session, walkContextOf(session)))
    }

    @Test
    fun `nextPageOrNull - Returns CollectClaims where the end-user went back to it, though no claim is missing`() =
        runTest {
            val session = sessionHoldingAnAccount()
            every { session.reopenedStep } returns InteractiveFlowStep.CLAIMS
            givenClaimsCollected(session)
            coEvery { claimsManager.listMissingClaims(session, oauth2, client, collectedClaims) } returns emptyList()

            assertEquals(
                InteractiveFlowStepPage.CollectClaims,
                handler.nextPageOrNull(session, walkContextOf(session))
            )
        }

    @Test
    fun `prepareUndo - Shows the claims page again where it collects a claim`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val reopened = mockk<OnGoingInteractiveFlowSession>()
        coEvery { claimsManager.listCollectableClaims(session) } returns listOf(mockk<EnabledClaim>())
        coEvery { sessionManager.setReopenedStep(session, InteractiveFlowStep.CLAIMS) } returns reopened

        val undo = handler.prepareUndo(session) as PreparedUndo.Apply

        assertSame(reopened, undo.apply(session))
    }

    @Test
    fun `prepareUndo - Passes over a claims page that collects nothing to show`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        coEvery { claimsManager.listCollectableClaims(session) } returns emptyList()

        assertEquals(PreparedUndo.Pass, handler.prepareUndo(session))
    }

    @Test
    fun `nextPageOrNull - Refuses a session holding no account`() = runTest {
        // Neither manager is stubbed: reaching the assertion proves the refusal came before either was asked.
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { userId } returns null
        }

        coAssertThrowsBusinessException("flow.claims.missing_user") {
            handler.nextPageOrNull(session, walkContextOf(session))
        }
    }

    @Test
    fun `debugInformation - Names the claims still missing`() = runTest {
        val session = sessionHoldingAnAccount()
        givenClaimsCollected(session)
        coEvery { claimsManager.listMissingClaims(session, oauth2, client, collectedClaims) } returns listOf(
            claimOf("email"),
            claimOf("given_name")
        )

        assertEquals(
            listOf(DebugInformation.TextList("missing_claims", listOf("email", "given_name"))),
            handler.debugInformation(session)
        )
    }

    @Test
    fun `debugInformation - Names no claim once none is missing`() = runTest {
        val session = sessionHoldingAnAccount()
        givenClaimsCollected(session)
        coEvery { claimsManager.listMissingClaims(session, oauth2, client, collectedClaims) } returns emptyList()

        assertEquals(
            listOf(DebugInformation.TextList("missing_claims", emptyList())),
            handler.debugInformation(session)
        )
    }

    @Test
    fun `debugInformation - Emits the code with no value for a session holding no account`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { userId } returns null
        }

        assertEquals(UNSET, handler.debugInformation(session))
    }

    @Test
    fun `debugInformation - Emits the code with no value for a session no longer running`() = runTest {
        // Nothing is stubbed on the session: reaching the assertion proves none of it was read.
        val session = mockk<FailedInteractiveFlowSession>()

        assertEquals(UNSET, handler.debugInformation(session))
    }

    @Test
    fun `debugInformation - Emits the code with no value for a session carrying no OAuth2 record`() = runTest {
        val session = sessionHoldingAnAccount()
        coEvery { authorizationManager.fetchOAuth2(session) } throws businessExceptionOf(
            "auth.interactive_flow_session.oauth2.missing"
        )

        assertEquals(UNSET, handler.debugInformation(session))
    }

    @Test
    fun `debugInformation - Emits the code with no value where the client is no longer configured`() = runTest {
        val session = sessionHoldingAnAccount()
        coEvery { authorizationManager.fetchOAuth2(session) } returns oauth2
        coEvery { authorizationManager.getClient(oauth2) } throws businessExceptionOf("client.invalid_client_id")

        assertEquals(UNSET, handler.debugInformation(session))
    }

    private fun sessionHoldingAnAccount() = mockk<OnGoingInteractiveFlowSession> {
        every { userId } returns accountId
    }

    private fun walkContextOf(session: OnGoingInteractiveFlowSession) = walkContextOpener.open(session)

    private fun givenClaimsCollected(session: OnGoingInteractiveFlowSession) {
        every { oauth2.consentedScopes } returns SCOPES
        coEvery { authorizationManager.fetchOAuth2(session) } returns oauth2
        coEvery { authorizationManager.getClient(oauth2) } returns client
        coEvery {
            consentAwareCollectedClaimManager.findByUserIdAndCollectedInFlow(accountId, client, SCOPES)
        } returns collectedClaims
    }

    private fun claimOf(id: String) = mockk<EnabledClaim> {
        every { this@mockk.id } returns id
    }

    private companion object {
        val SCOPES = listOf("profile")
        val UNSET = listOf(DebugInformation.TextList("missing_claims", null))
    }
}
