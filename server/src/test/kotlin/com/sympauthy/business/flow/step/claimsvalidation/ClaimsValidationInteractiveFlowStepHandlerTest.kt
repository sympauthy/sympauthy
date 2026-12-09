package com.sympauthy.business.flow.step.claimsvalidation

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.claim.CollectedClaim
import com.sympauthy.business.claim.ConsentAwareCollectedClaimManager
import com.sympauthy.business.client.Client
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.exception.coAssertThrowsBusinessException
import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.FailedInteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowWalkContextOpener
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.PreparedUndo
import com.sympauthy.business.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2Authorize
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.validationcode.ValidationCodeMedia.EMAIL
import com.sympauthy.business.validationcode.ValidationCodeMedia.SMS
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.util.*

@ExtendWith(MockKExtension::class)
class ClaimsValidationInteractiveFlowStepHandlerTest {

    @MockK
    lateinit var authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager

    @MockK
    lateinit var claimValidationManager: ClaimsValidationInteractiveFlowStepManager

    @MockK
    lateinit var consentAwareCollectedClaimManager: ConsentAwareCollectedClaimManager

    private val walkContextOpener by lazy {
        InteractiveFlowWalkContextOpener(authorizationManager, consentAwareCollectedClaimManager)
    }

    private val handler by lazy {
        ClaimsValidationInteractiveFlowStepHandler(claimValidationManager, walkContextOpener)
    }

    private val accountId = UUID.randomUUID()
    private val oauth2 = mockk<InteractiveFlowSessionTypeOAuth2Authorize>()
    private val audience = mockk<Audience>()
    private val client = mockk<Client> {
        every { this@mockk.audience } returns this@ClaimsValidationInteractiveFlowStepHandlerTest.audience
    }
    private val collectedClaims = listOf(mockk<CollectedClaim>())

    @Test
    fun `prepareUndo - Passes over the step`() = runTest {
        assertEquals(PreparedUndo.Pass, handler.prepareUndo(mockk()))
    }

    @Test
    fun `nextPageOrNull - Returns ValidateClaims for the first media a claim waits to be validated by`() = runTest {
        val session = sessionHoldingAnAccount()
        givenClaimsCollected(session)
        coEvery { claimValidationManager.listMediaToValidate(audience, collectedClaims) } returns listOf(SMS, EMAIL)

        assertEquals(
            InteractiveFlowStepPage.ValidateClaims(SMS),
            handler.nextPageOrNull(session, walkContextOf(session))
        )
    }

    @Test
    fun `nextPageOrNull - Returns ValidateClaims for the email once it is the only media left`() = runTest {
        val session = sessionHoldingAnAccount()
        givenClaimsCollected(session)
        coEvery { claimValidationManager.listMediaToValidate(audience, collectedClaims) } returns listOf(EMAIL)

        assertEquals(
            InteractiveFlowStepPage.ValidateClaims(EMAIL),
            handler.nextPageOrNull(session, walkContextOf(session))
        )
    }

    @Test
    fun `nextPageOrNull - Returns null once no claim waits to be validated`() = runTest {
        val session = sessionHoldingAnAccount()
        givenClaimsCollected(session)
        coEvery { claimValidationManager.listMediaToValidate(audience, collectedClaims) } returns emptyList()

        assertNull(handler.nextPageOrNull(session, walkContextOf(session)))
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
    fun `debugInformation - Names the media a claim waits to be validated by`() = runTest {
        val session = sessionHoldingAnAccount()
        givenClaimsCollected(session)
        coEvery { claimValidationManager.listMediaToValidate(audience, collectedClaims) } returns listOf(EMAIL, SMS)

        assertEquals(
            listOf(DebugInformation.TextList("validation_media", listOf("email", "sms"))),
            handler.debugInformation(session)
        )
    }

    @Test
    fun `debugInformation - Names no media once nothing waits to be validated`() = runTest {
        val session = sessionHoldingAnAccount()
        givenClaimsCollected(session)
        coEvery { claimValidationManager.listMediaToValidate(audience, collectedClaims) } returns emptyList()

        assertEquals(
            listOf(DebugInformation.TextList("validation_media", emptyList())),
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

    private companion object {
        val SCOPES = listOf("profile")
        val UNSET = listOf(DebugInformation.TextList("validation_media", null))
    }
}
