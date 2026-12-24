package com.sympauthy.business.flow.step.claimsvalidation

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.audience.FirstPartyConsent
import com.sympauthy.business.claim.ClaimManager
import com.sympauthy.business.claim.CollectedClaim
import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.claim.ConsentAwareCollectedClaimManager
import com.sympauthy.business.claim.EnabledClaim
import com.sympauthy.business.claim.OpenIdConnectClaimId
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientKind
import com.sympauthy.business.exception.coAssertThrowsBusinessException
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.mfa.InteractiveFlowSessionMfaManager
import com.sympauthy.business.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2Authorize
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.user.User
import com.sympauthy.business.validationcode.ValidationCode
import com.sympauthy.business.validationcode.ValidationCodeManager
import com.sympauthy.business.validationcode.ValidationCodeMedia.EMAIL
import com.sympauthy.business.validationcode.ValidationCodeMedia.SMS
import com.sympauthy.business.validationcode.ValidationCodeReason.EMAIL_CLAIM
import com.sympauthy.business.validationcode.ValidationCodeReason.PHONE_NUMBER_CLAIM
import com.sympauthy.data.lock.ObjectLockRepository
import com.sympauthy.platform.lock.HeldStripes
import com.sympauthy.platform.lock.LockKey
import com.sympauthy.platform.lock.LockManager
import com.sympauthy.platform.telemetry.AuthenticationMetrics
import com.sympauthy.platform.telemetry.LockMetrics
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.opentelemetry.api.OpenTelemetry
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.util.*

@ExtendWith(MockKExtension::class)
class ClaimsValidationInteractiveFlowStepManagerTest {

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var collectedClaimManager: CollectedClaimManager

    @MockK
    lateinit var consentAwareCollectedClaimManager: ConsentAwareCollectedClaimManager

    @MockK
    lateinit var authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager

    @MockK
    lateinit var validationCodeManager: ValidationCodeManager

    @SpyK
    var authenticationMetrics = AuthenticationMetrics(OpenTelemetry.noop())

    @MockK
    lateinit var mfaManager: InteractiveFlowSessionMfaManager

    private val objectLockRepository = mockk<ObjectLockRepository>(relaxed = true)

    /** The real manager over the stripe table, so a test can say which row was taken before what. */
    var lockManager: LockManager = LockManager(objectLockRepository, HeldStripes(), LockMetrics(OpenTelemetry.noop()))

    @SpyK
    @InjectMockKs
    lateinit var manager: ClaimsValidationInteractiveFlowStepManager

    @Test
    fun `getUnfilteredReasonsToSendValidationCode - Verify a collected email that is not verified`() {
        val emailClaim = mockk<EnabledClaim> {
            every { id } returns OpenIdConnectClaimId.EMAIL
            every { belongsToAudience(AUDIENCE) } returns true
        }
        val collectedClaim = mockk<CollectedClaim> {
            every { claim } returns emailClaim
            every { value } returns "ada@example.com"
            every { verified } returns false
        }

        every { manager.validationCodeReasons } returns listOf(EMAIL_CLAIM)
        every { manager.getClaimValidatedBy(EMAIL_CLAIM) } returns emailClaim

        val result = manager.getUnfilteredReasonsToSendValidationCode(
            audience,
            collectedClaims = listOf(collectedClaim)
        )

        assertTrue(result.contains(EMAIL_CLAIM))
    }

    @Test
    fun `getUnfilteredReasonsToSendValidationCode - Ask nothing of a claim no value was collected for`() {
        // No id is stubbed: an empty set of collected claims is not searched by it.
        val emailClaim = mockk<EnabledClaim> {
            every { belongsToAudience(AUDIENCE) } returns true
        }

        every { manager.validationCodeReasons } returns listOf(EMAIL_CLAIM)
        every { manager.getClaimValidatedBy(EMAIL_CLAIM) } returns emailClaim

        val result = manager.getUnfilteredReasonsToSendValidationCode(
            audience,
            collectedClaims = emptyList()
        )

        assertFalse(result.contains(EMAIL_CLAIM))
    }

    @Test
    fun `getUnfilteredReasonsToSendValidationCode - Ask nothing of a claim whose value was cleared`() {
        val emailClaim = mockk<EnabledClaim> {
            every { id } returns OpenIdConnectClaimId.EMAIL
            every { belongsToAudience(AUDIENCE) } returns true
        }
        val cleared = mockk<CollectedClaim> {
            every { claim } returns emailClaim
            every { value } returns null
        }

        every { manager.validationCodeReasons } returns listOf(EMAIL_CLAIM)
        every { manager.getClaimValidatedBy(EMAIL_CLAIM) } returns emailClaim

        val result = manager.getUnfilteredReasonsToSendValidationCode(
            audience,
            collectedClaims = listOf(cleared)
        )

        assertFalse(result.contains(EMAIL_CLAIM))
    }

    @Test
    fun `getUnfilteredReasonsToSendValidationCode - Ask nothing of a claim restricted to another audience`() {
        // No collected claim is handed in: the reason must be refused on the audience alone, before the claim
        // it validates is ever looked for — an absent one is what reads as unverified.
        val emailClaim = mockk<EnabledClaim> {
            every { belongsToAudience(AUDIENCE) } returns false
        }

        every { manager.validationCodeReasons } returns listOf(EMAIL_CLAIM)
        every { manager.getClaimValidatedBy(EMAIL_CLAIM) } returns emailClaim

        val result = manager.getUnfilteredReasonsToSendValidationCode(
            audience,
            collectedClaims = emptyList()
        )

        assertFalse(result.contains(EMAIL_CLAIM))
    }

    @Test
    fun `getUnfilteredReasonsToSendValidationCode - Do not verify email if claim already verified`() {
        val emailClaim = mockk<EnabledClaim> {
            every { id } returns OpenIdConnectClaimId.EMAIL
            every { belongsToAudience(AUDIENCE) } returns true
        }
        val collectedClaim = mockk<CollectedClaim> {
            every { claim } returns emailClaim
            every { value } returns "ada@example.com"
            every { verified } returns true
        }

        every { manager.validationCodeReasons } returns listOf(EMAIL_CLAIM)
        every { manager.getClaimValidatedBy(EMAIL_CLAIM) } returns emailClaim

        val result = manager.getUnfilteredReasonsToSendValidationCode(
            audience,
            collectedClaims = listOf(collectedClaim)
        )

        assertFalse(result.contains(EMAIL_CLAIM))
    }

    @Test
    fun `listMediaToValidate - Name the media of each claim left to validate, once each`() = runTest {
        val collectedClaims = listOf(mockk<CollectedClaim>())
        every {
            manager.getReasonsToSendValidationCode(audience, collectedClaims)
        } returns listOf(PHONE_NUMBER_CLAIM, EMAIL_CLAIM)

        assertEquals(listOf(SMS, EMAIL), manager.listMediaToValidate(audience, collectedClaims))
    }

    @Test
    fun `listMediaToValidate - Name none once nothing is left to validate`() = runTest {
        val collectedClaims = listOf(mockk<CollectedClaim>())
        every { manager.getReasonsToSendValidationCode(audience, collectedClaims) } returns emptyList()

        assertTrue(manager.listMediaToValidate(audience, collectedClaims).isEmpty())
    }

    @Test
    fun `getOrSendValidationCode - Send code to media`() = runTest {
        val session = sessionPastItsSecondFactor()
        val user = user()
        val collectedClaims = listOf(mockk<CollectedClaim>())
        val reasons = listOf(EMAIL_CLAIM)
        val validationCode = mockk<ValidationCode>()

        stubCollectedClaims(session, user.id, collectedClaims)
        every { manager.getReasonsToSendValidationCode(audience, collectedClaims) } returns reasons
        stubLatestCodes(session, collectedClaims, sentToValue = null, sentToAny = null)
        coEvery {
            validationCodeManager.queueRequiredValidationCodes(
                user = user,
                session = session,
                collectedClaims = collectedClaims,
                reasons = reasons,
            )
        } returns listOf(validationCode)

        val result = manager.getOrSendValidationCode(session = session, user = user, media = EMAIL)

        assertSame(validationCode, result)
    }

    @Test
    fun `getOrSendValidationCode - Read the claims and the code sent earlier under the session's lock`() = runTest {
        val session = sessionPastItsSecondFactor()
        val user = user()
        val collectedClaims = listOf(mockk<CollectedClaim>())
        val reasons = listOf(EMAIL_CLAIM)
        val earlierCode = mockk<ValidationCode>()

        stubCollectedClaims(session, user.id, collectedClaims)
        every { manager.getReasonsToSendValidationCode(audience, collectedClaims) } returns reasons
        stubLatestCodes(session, collectedClaims, sentToValue = null, sentToAny = earlierCode)
        every { validationCodeManager.canBeRefreshed(earlierCode) } returns true
        coEvery {
            validationCodeManager.queueRequiredValidationCodes(user, session, collectedClaims, reasons)
        } returns listOf(mockk())

        manager.getOrSendValidationCode(session = session, user = user, media = EMAIL)

        val stripe = LockKey.InteractiveFlowSession(session.id).stripe
        val userId = user.id
        coVerifyOrder {
            objectLockRepository.lock(stripe)
            consentAwareCollectedClaimManager.findByUserIdAndCollectedInFlow(userId, client, emptyList())
            validationCodeManager.findCodeSentByMediaDuringSession(session, EMAIL, true)
            validationCodeManager.canBeRefreshed(earlierCode)
            validationCodeManager.queueRequiredValidationCodes(user, session, collectedClaims, reasons)
        }
    }

    @Test
    fun `getOrSendValidationCode - Return the code sent to the value the claim holds`() = runTest {
        val session = sessionPastItsSecondFactor()
        val user = user()
        val collectedClaims = listOf(mockk<CollectedClaim>())
        val existingValidationCode = mockk<ValidationCode>()

        stubCollectedClaims(session, user.id, collectedClaims)
        every { manager.getReasonsToSendValidationCode(audience, collectedClaims) } returns listOf(EMAIL_CLAIM)
        stubLatestCodes(session, collectedClaims, sentToValue = existingValidationCode, sentToAny = mockk())

        val result = manager.getOrSendValidationCode(session = session, user = user, media = EMAIL)

        assertSame(existingValidationCode, result)
        coVerify(exactly = 0) { validationCodeManager.queueRequiredValidationCodes(any(), any(), any(), any()) }
    }

    @Test
    fun `getOrSendValidationCode - Return the code sent to another value until it can be refreshed`() = runTest {
        val session = sessionPastItsSecondFactor()
        val user = user()
        val collectedClaims = listOf(mockk<CollectedClaim>())
        val earlierCode = mockk<ValidationCode>()

        stubCollectedClaims(session, user.id, collectedClaims)
        every { manager.getReasonsToSendValidationCode(audience, collectedClaims) } returns listOf(EMAIL_CLAIM)
        stubLatestCodes(session, collectedClaims, sentToValue = null, sentToAny = earlierCode)
        every { validationCodeManager.canBeRefreshed(earlierCode) } returns false

        val result = manager.getOrSendValidationCode(session = session, user = user, media = EMAIL)

        assertSame(earlierCode, result)
        coVerify(exactly = 0) { validationCodeManager.queueRequiredValidationCodes(any(), any(), any(), any()) }
    }

    @Test
    fun `getOrSendValidationCode - Send a code to a value written since a code that can be refreshed`() = runTest {
        val session = sessionPastItsSecondFactor()
        val user = user()
        val collectedClaims = listOf(mockk<CollectedClaim>())
        val reasons = listOf(EMAIL_CLAIM)
        val earlierCode = mockk<ValidationCode>()
        val validationCode = mockk<ValidationCode>()

        stubCollectedClaims(session, user.id, collectedClaims)
        every { manager.getReasonsToSendValidationCode(audience, collectedClaims) } returns reasons
        stubLatestCodes(session, collectedClaims, sentToValue = null, sentToAny = earlierCode)
        every { validationCodeManager.canBeRefreshed(earlierCode) } returns true
        coEvery {
            validationCodeManager.queueRequiredValidationCodes(
                user = user,
                session = session,
                collectedClaims = collectedClaims,
                reasons = reasons,
            )
        } returns listOf(validationCode)

        val result = manager.getOrSendValidationCode(session = session, user = user, media = EMAIL)

        assertSame(validationCode, result)
    }

    @Test
    fun `getOrSendValidationCode - Return null if no reason to send code to media`() = runTest {
        val session = sessionPastItsSecondFactor()
        val user = user()
        val collectedClaims = listOf(mockk<CollectedClaim>())

        stubCollectedClaims(session, user.id, collectedClaims)
        every {
            manager.getReasonsToSendValidationCode(audience, collectedClaims)
        } returns listOf(PHONE_NUMBER_CLAIM)

        val result = manager.getOrSendValidationCode(session = session, user = user, media = EMAIL)

        assertNull(result)
    }

    @Test
    fun `getOrSendValidationCode - Send nothing while the second factor is still to be passed`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        coEvery { mfaManager.isMfaPending(session) } returns true

        val result = manager.getOrSendValidationCode(session = session, user = mockk(), media = EMAIL)

        assertNull(result)
        coVerify(exactly = 0) { authorizationManager.fetchOAuth2(any()) }
        coVerify(exactly = 0) { validationCodeManager.queueRequiredValidationCodes(any(), any(), any(), any()) }
    }

    @Test
    fun `resendValidationCode - Send new validation code if previous is expired`() = runTest {
        val session = sessionPastItsSecondFactor()
        val user = user()
        val expiredCode = mockk<ValidationCode>()
        val refreshedCode = mockk<ValidationCode>()
        val collectedClaims = listOf(mockk<CollectedClaim>())

        stubLatestCodeSentToAny(session, expiredCode)
        every { validationCodeManager.canBeRefreshed(expiredCode) } returns true
        stubCollectedClaims(session, user.id, collectedClaims)
        every { manager.getReasonsToSendValidationCode(audience, collectedClaims) } returns listOf(EMAIL_CLAIM)
        coEvery {
            validationCodeManager.refreshAndQueueValidationCode(
                user = user,
                session = session,
                collectedClaims = collectedClaims,
                validationCode = expiredCode,
            )
        } returns ValidationCodeManager.RefreshResult(
            refreshed = true,
            validationCode = refreshedCode,
        )

        val result = manager.resendValidationCode(session = session, user = user, media = EMAIL)

        assertTrue(result.resent)
        assertSame(refreshedCode, result.validationCode)
    }

    @Test
    fun `resendValidationCode - Read the code it refreshes under the session's lock`() = runTest {
        val session = sessionPastItsSecondFactor()
        val user = user()
        val expiredCode = mockk<ValidationCode>()
        val collectedClaims = listOf(mockk<CollectedClaim>())

        stubLatestCodeSentToAny(session, expiredCode)
        every { validationCodeManager.canBeRefreshed(expiredCode) } returns true
        stubCollectedClaims(session, user.id, collectedClaims)
        every { manager.getReasonsToSendValidationCode(audience, collectedClaims) } returns listOf(EMAIL_CLAIM)
        coEvery {
            validationCodeManager.refreshAndQueueValidationCode(user, session, collectedClaims, expiredCode)
        } returns ValidationCodeManager.RefreshResult(refreshed = true, validationCode = mockk())

        manager.resendValidationCode(session = session, user = user, media = EMAIL)

        val stripe = LockKey.InteractiveFlowSession(session.id).stripe
        coVerifyOrder {
            objectLockRepository.lock(stripe)
            validationCodeManager.findLatestCodeSentByMediaDuringSession(
                session, EMAIL, null, listOf(EMAIL_CLAIM, PHONE_NUMBER_CLAIM), true
            )
            validationCodeManager.refreshAndQueueValidationCode(user, session, collectedClaims, expiredCode)
        }
    }

    @Test
    fun `resendValidationCode - Do nothing if no code previously sent`() = runTest {
        val session = sessionPastItsSecondFactor()

        stubLatestCodeSentToAny(session, null)

        val result = manager.resendValidationCode(session = session, user = mockk(), media = EMAIL)

        assertEquals(false, result.resent)
        assertNull(result.validationCode)
        coVerify(exactly = 0) { authorizationManager.fetchOAuth2(any()) }
    }

    @Test
    fun `resendValidationCode - Do nothing if previous code is not refreshable`() = runTest {
        val session = sessionPastItsSecondFactor()
        val existingCode = mockk<ValidationCode>()

        stubLatestCodeSentToAny(session, existingCode)
        every { validationCodeManager.canBeRefreshed(existingCode) } returns false

        val result = manager.resendValidationCode(session = session, user = mockk(), media = EMAIL)

        assertEquals(false, result.resent)
        assertSame(existingCode, result.validationCode)
        coVerify(exactly = 0) { authorizationManager.fetchOAuth2(any()) }
    }

    @Test
    fun `resendValidationCode - Do nothing if no claim is left to validate through the media`() = runTest {
        val session = sessionPastItsSecondFactor()
        val user = user()
        val existingCode = mockk<ValidationCode>()
        val collectedClaims = emptyList<CollectedClaim>()

        stubLatestCodeSentToAny(session, existingCode)
        every { validationCodeManager.canBeRefreshed(existingCode) } returns true
        stubCollectedClaims(session, user.id, collectedClaims)
        every { manager.getReasonsToSendValidationCode(audience, collectedClaims) } returns emptyList()

        val result = manager.resendValidationCode(session = session, user = user, media = EMAIL)

        assertEquals(false, result.resent)
        assertSame(existingCode, result.validationCode)
        coVerify(exactly = 0) { validationCodeManager.refreshAndQueueValidationCode(any(), any(), any(), any()) }
    }

    @Test
    fun `resendValidationCode - Resend nothing while the second factor is still to be passed`() =
        runTest {
            val session = mockk<OnGoingInteractiveFlowSession>()
            coEvery { mfaManager.isMfaPending(session) } returns true

            val result = manager.resendValidationCode(session = session, user = mockk(), media = EMAIL)

            assertEquals(false, result.resent)
            assertNull(result.validationCode)
            coVerify(exactly = 0) {
                validationCodeManager.findLatestCodeSentByMediaDuringSession(any(), any(), any(), any(), any())
            }
            coVerify(exactly = 0) { validationCodeManager.refreshAndQueueValidationCode(any(), any(), any(), any()) }
        }

    @Test
    fun `validateClaimsByCode - Validate claims`() = runTest {
        val user = mockk<User>()
        val session = sessionPastItsSecondFactor()
        val media = EMAIL
        val reason = EMAIL_CLAIM
        val validCode = "123456"
        val validValidationCode = mockk<ValidationCode> {
            every { code } returns validCode
            every { reasons } returns listOf(reason)
            every { recipient } returns "ada@example.com"
            every { expired } returns false
        }
        val emailClaim = mockk<EnabledClaim>()

        coEvery {
            manager.findCodesSentDuringSession(session = session, media = media)
        } returns listOf(validValidationCode)
        every { manager.getClaimValidatedBy(reason) } returns emailClaim
        coEvery {
            collectedClaimManager.markClaimsVerified(
                user = user,
                claims = listOf(emailClaim),
                value = "ada@example.com"
            )
        } returns true

        manager.validateClaimsByCode(
            session = session,
            user = user,
            media = media,
            code = validCode,
        )

        coVerify {
            collectedClaimManager.markClaimsVerified(
                user = user,
                claims = listOf(emailClaim),
                value = "ada@example.com"
            )
        }
    }

    @Test
    fun `validateClaimsByCode - Invalid if the claim no longer holds the value the code was sent to`() = runTest {
        val user = mockk<User>()
        val session = sessionPastItsSecondFactor()
        val media = EMAIL
        val reason = EMAIL_CLAIM
        val validCode = "123456"
        val validValidationCode = mockk<ValidationCode> {
            every { code } returns validCode
            every { reasons } returns listOf(reason)
            every { recipient } returns "ada@example.com"
            every { expired } returns false
        }
        val emailClaim = mockk<EnabledClaim>()

        coEvery {
            manager.findCodesSentDuringSession(session = session, media = media)
        } returns listOf(validValidationCode)
        every { manager.getClaimValidatedBy(reason) } returns emailClaim
        coEvery {
            collectedClaimManager.markClaimsVerified(
                user = user,
                claims = listOf(emailClaim),
                value = "ada@example.com"
            )
        } returns false

        coAssertThrowsBusinessException("flow.claim_validation.invalid_code") {
            manager.validateClaimsByCode(
                session = session,
                user = user,
                media = media,
                code = validCode,
            )
        }
    }

    @Test
    fun `validateClaimsByCode - Invalid if no code is matching`() = runTest {
        val session = sessionPastItsSecondFactor()
        val media = EMAIL
        val validValidationCode = mockk<ValidationCode> {
            every { code } returns "123456"
        }

        coEvery {
            manager.findCodesSentDuringSession(session = session, media = media)
        } returns listOf(validValidationCode)

        coAssertThrowsBusinessException("flow.claim_validation.invalid_code") {
            manager.validateClaimsByCode(
                session = session,
                user = mockk(),
                media = media,
                code = "654321",
            )
        }
    }

    @Test
    fun `validateClaimsByCode - Invalid if code is expired`() = runTest {
        val session = sessionPastItsSecondFactor()
        val media = EMAIL
        val validCode = "123456"
        val validValidationCode = mockk<ValidationCode> {
            every { code } returns validCode
            every { expired } returns true
        }

        coEvery {
            manager.findCodesSentDuringSession(session = session, media = media)
        } returns listOf(validValidationCode)

        coAssertThrowsBusinessException("flow.claim_validation.expired_code") {
            manager.validateClaimsByCode(
                session = session,
                user = mockk(),
                media = media,
                code = validCode,
            )
        }
    }

    @Test
    fun `validateClaimsByCode - Check nothing while the second factor is still to be passed`() =
        runTest {
            val session = mockk<OnGoingInteractiveFlowSession>()
            coEvery { mfaManager.isMfaPending(session) } returns true

            manager.validateClaimsByCode(session = session, user = mockk(), media = EMAIL, code = "123456")

            coVerify(exactly = 0) { manager.findCodesSentDuringSession(any(), any()) }
            coVerify(exactly = 0) { collectedClaimManager.markClaimsVerified(any(), any(), any()) }
        }

    private fun sessionPastItsSecondFactor(): OnGoingInteractiveFlowSession {
        val sessionId = UUID.randomUUID()
        val session = mockk<OnGoingInteractiveFlowSession> { every { id } returns sessionId }
        coEvery { mfaManager.isMfaPending(session) } returns false
        return session
    }

    private fun user(): User {
        val userId = UUID.randomUUID()
        return mockk { every { id } returns userId }
    }

    /**
     * Stub the latest email code the [session] sent to the value [collectedClaims] hold, and, where there is none,
     * the latest it sent to any value, both answered from one read of the codes.
     */
    private fun stubLatestCodes(
        session: OnGoingInteractiveFlowSession,
        collectedClaims: List<CollectedClaim>,
        sentToValue: ValidationCode?,
        sentToAny: ValidationCode?
    ) {
        val codes = listOfNotNull(sentToValue, sentToAny)
        val reasons = listOf(EMAIL_CLAIM, PHONE_NUMBER_CLAIM)
        every { validationCodeManager.getRecipientOrNull(EMAIL, collectedClaims) } returns "ada@example.com"
        coEvery {
            validationCodeManager.findCodeSentByMediaDuringSession(session, EMAIL, includesExpired = true)
        } returns codes
        every { validationCodeManager.getLatestCodeOrNull(codes, "ada@example.com", reasons) } returns sentToValue
        every { validationCodeManager.getLatestCodeOrNull(codes, null, reasons) } returns (sentToValue ?: sentToAny)
    }

    private fun stubLatestCodeSentToAny(session: OnGoingInteractiveFlowSession, code: ValidationCode?) {
        coEvery {
            validationCodeManager.findLatestCodeSentByMediaDuringSession(
                session = session,
                media = EMAIL,
                recipient = null,
                reasons = listOf(EMAIL_CLAIM, PHONE_NUMBER_CLAIM),
                includesExpired = true,
            )
        } returns code
    }

    private fun stubCollectedClaims(
        session: OnGoingInteractiveFlowSession,
        userId: UUID,
        collectedClaims: List<CollectedClaim>
    ) {
        val oauth2 = oauth2()
        coEvery { authorizationManager.fetchOAuth2(session) } returns oauth2
        stubCollectedClaims(oauth2, userId, collectedClaims)
    }

    private fun stubCollectedClaims(
        oauth2: InteractiveFlowSessionTypeOAuth2Authorize,
        userId: UUID,
        collectedClaims: List<CollectedClaim>
    ) {
        coEvery { authorizationManager.getClient(oauth2) } returns client
        coEvery {
            consentAwareCollectedClaimManager.findByUserIdAndCollectedInFlow(userId, client, emptyList())
        } returns collectedClaims
    }

    private fun oauth2() = mockk<InteractiveFlowSessionTypeOAuth2Authorize> {
        every { consentedScopes } returns emptyList()
    }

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
}
