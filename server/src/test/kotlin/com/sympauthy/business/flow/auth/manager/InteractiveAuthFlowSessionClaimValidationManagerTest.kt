package com.sympauthy.business.flow.auth.manager

import com.sympauthy.business.audience.model.Audience
import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.claim.manager.CollectedClaimManager
import com.sympauthy.business.claim.manager.ConsentAwareCollectedClaimManager
import com.sympauthy.business.claim.model.CollectedClaim
import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.claim.model.OpenIdConnectClaimId
import com.sympauthy.business.client.model.Client
import com.sympauthy.business.exception.coAssertThrowsBusinessException
import com.sympauthy.business.flow.model.InteractiveFlowSessionOAuth2
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.oauth2.manager.InteractiveFlowSessionOAuth2Manager
import com.sympauthy.business.user.model.User
import com.sympauthy.business.validationcode.manager.ValidationCodeManager
import com.sympauthy.business.validationcode.model.ValidationCode
import com.sympauthy.business.validationcode.model.ValidationCodeMedia.EMAIL
import com.sympauthy.business.validationcode.model.ValidationCodeReason.EMAIL_CLAIM
import com.sympauthy.business.validationcode.model.ValidationCodeReason.PHONE_NUMBER_CLAIM
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics
import io.mockk.coEvery
import io.mockk.coVerify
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
class InteractiveAuthFlowSessionClaimValidationManagerTest {

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var collectedClaimManager: CollectedClaimManager

    @MockK
    lateinit var consentAwareCollectedClaimManager: ConsentAwareCollectedClaimManager

    @MockK
    lateinit var oauth2Manager: InteractiveFlowSessionOAuth2Manager

    @MockK
    lateinit var validationCodeManager: ValidationCodeManager

    @SpyK
    var authenticationMetrics = AuthenticationMetrics(OpenTelemetry.noop())

    @SpyK
    @InjectMockKs
    lateinit var manager: InteractiveAuthFlowSessionClaimValidationManager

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
    fun `getOrSendValidationCodes - Send code to media`() = runTest {
        val userId = UUID.randomUUID()
        val user = mockk<User> {
            every { id } returns userId
        }
        val consentedScopes = listOf("openid", "profile")
        val session = mockk<OnGoingInteractiveFlowSession>()
        val oauth2 = mockk<InteractiveFlowSessionOAuth2> {
            every { this@mockk.consentedScopes } returns consentedScopes
        }
        val media = EMAIL
        val collectedClaims = listOf(mockk<CollectedClaim>())
        val reasons = listOf(EMAIL_CLAIM)
        val validationCode = mockk<ValidationCode>()

        coEvery { oauth2Manager.fetchOAuth2(session) } returns oauth2
        coEvery { oauth2Manager.getClient(oauth2) } returns client
        coEvery {
            consentAwareCollectedClaimManager.findByUserIdAndCollectedInFlow(
                userId, client, consentedScopes
            )
        } returns collectedClaims
        every {
            manager.getReasonsToSendValidationCode(audience, collectedClaims)
        } returns reasons
        every { validationCodeManager.getRecipientOrNull(media, collectedClaims) } returns "ada@example.com"
        coEvery {
            validationCodeManager.findLatestCodeSentByMediaDuringSession(
                session = session,
                media = media,
                recipient = "ada@example.com",
                reasons = listOf(EMAIL_CLAIM, PHONE_NUMBER_CLAIM),
                includesExpired = true,
            )
        } returns null
        coEvery {
            validationCodeManager.queueRequiredValidationCodes(
                user = user,
                session = session,
                collectedClaims = any(),
                reasons = reasons,
            )
        } returns listOf(validationCode)

        val result = manager.getOrSendValidationCode(
            session = session,
            user = user,
            media = media,
        )

        assertSame(validationCode, result)
    }

    @Test
    fun `getOrSendValidationCodes - Return existing code`() = runTest {
        val userId = UUID.randomUUID()
        val user = mockk<User> {
            every { id } returns userId
        }
        val consentedScopes = listOf("openid", "profile")
        val session = mockk<OnGoingInteractiveFlowSession>()
        val oauth2 = mockk<InteractiveFlowSessionOAuth2> {
            every { this@mockk.consentedScopes } returns consentedScopes
        }
        val media = EMAIL
        val collectedClaims = listOf(mockk<CollectedClaim>())
        val existingValidationCode = mockk<ValidationCode> {
        }

        coEvery { oauth2Manager.fetchOAuth2(session) } returns oauth2
        coEvery { oauth2Manager.getClient(oauth2) } returns client
        coEvery {
            consentAwareCollectedClaimManager.findByUserIdAndCollectedInFlow(
                userId, client, consentedScopes
            )
        } returns collectedClaims
        every {
            manager.getReasonsToSendValidationCode(audience, collectedClaims)
        } returns listOf(EMAIL_CLAIM)
        every { validationCodeManager.getRecipientOrNull(media, collectedClaims) } returns "ada@example.com"
        coEvery {
            validationCodeManager.findLatestCodeSentByMediaDuringSession(
                session = session,
                media = media,
                recipient = "ada@example.com",
                reasons = listOf(EMAIL_CLAIM, PHONE_NUMBER_CLAIM),
                includesExpired = true,
            )
        } returns existingValidationCode

        val result = manager.getOrSendValidationCode(
            session = session,
            user = user,
            media = media,
        )

        assertEquals(existingValidationCode, result)
    }

    @Test
    fun `getOrSendValidationCodes - Return null if no reason to send code to media`() = runTest {
        val userId = UUID.randomUUID()
        val user = mockk<User> {
            every { id } returns userId
        }
        val consentedScopes = listOf("openid", "profile")
        val session = mockk<OnGoingInteractiveFlowSession>()
        val oauth2 = mockk<InteractiveFlowSessionOAuth2> {
            every { this@mockk.consentedScopes } returns consentedScopes
        }
        val media = EMAIL
        val collectedClaims = listOf(mockk<CollectedClaim> {
        })
        val reasons = listOf(PHONE_NUMBER_CLAIM)

        coEvery { oauth2Manager.fetchOAuth2(session) } returns oauth2
        coEvery { oauth2Manager.getClient(oauth2) } returns client
        coEvery {
            consentAwareCollectedClaimManager.findByUserIdAndCollectedInFlow(
                userId, client, consentedScopes
            )
        } returns collectedClaims
        every {
            manager.getReasonsToSendValidationCode(audience, collectedClaims)
        } returns reasons

        val result = manager.getOrSendValidationCode(
            session = session,
            user = user,
            media = media,
        )

        assertNull(result)
    }

    @Test
    fun `resendValidationCodes - Send new validation code if previous is expired`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val userId = UUID.randomUUID()
        val user = mockk<User> {
            every { id } returns userId
        }
        val media = EMAIL
        val expiredCode = mockk<ValidationCode>()
        val refreshedCode = mockk<ValidationCode>()
        val collectedClaims = listOf(mockk<CollectedClaim>())

        stubCollectedClaims(session, userId, collectedClaims)
        every { validationCodeManager.getRecipientOrNull(media, collectedClaims) } returns "ada@example.com"
        coEvery {
            validationCodeManager.findLatestCodeSentByMediaDuringSession(
                session = session,
                media = media,
                recipient = "ada@example.com",
                reasons = listOf(EMAIL_CLAIM, PHONE_NUMBER_CLAIM),
                includesExpired = true,
            )
        } returns expiredCode
        every { validationCodeManager.canBeRefreshed(expiredCode) } returns true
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

        val result = manager.resendValidationCode(
            session = session,
            user = user,
            media = media,
        )

        assertTrue(result.resent)
        assertSame(refreshedCode, result.validationCode)
    }

    @Test
    fun `resendValidationCodes - Do nothing if no code was sent to the value the claim holds`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val userId = UUID.randomUUID()
        val user = mockk<User> {
            every { id } returns userId
        }
        val media = EMAIL
        val collectedClaims = listOf(mockk<CollectedClaim>())

        stubCollectedClaims(session, userId, collectedClaims)
        every { validationCodeManager.getRecipientOrNull(media, collectedClaims) } returns "ada@example.com"
        coEvery {
            validationCodeManager.findLatestCodeSentByMediaDuringSession(
                session = session,
                media = media,
                recipient = "ada@example.com",
                reasons = listOf(EMAIL_CLAIM, PHONE_NUMBER_CLAIM),
                includesExpired = true,
            )
        } returns null

        val result = manager.resendValidationCode(
            session = session,
            user = user,
            media = media,
        )

        assertEquals(false, result.resent)
        assertNull(result.validationCode)
    }

    @Test
    fun `resendValidationCodes - Do nothing if the claim holds no value`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val userId = UUID.randomUUID()
        val user = mockk<User> {
            every { id } returns userId
        }
        val media = EMAIL
        val collectedClaims = emptyList<CollectedClaim>()

        stubCollectedClaims(session, userId, collectedClaims)
        every { validationCodeManager.getRecipientOrNull(media, collectedClaims) } returns null

        val result = manager.resendValidationCode(
            session = session,
            user = user,
            media = media,
        )

        assertEquals(false, result.resent)
        assertNull(result.validationCode)
    }

    @Test
    fun `resendValidationCodes - Do nothing if previous code is not refreshable`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val userId = UUID.randomUUID()
        val user = mockk<User> {
            every { id } returns userId
        }
        val media = EMAIL
        val existingCode = mockk<ValidationCode>()
        val collectedClaims = listOf(mockk<CollectedClaim>())

        stubCollectedClaims(session, userId, collectedClaims)
        every { validationCodeManager.getRecipientOrNull(media, collectedClaims) } returns "ada@example.com"
        coEvery {
            validationCodeManager.findLatestCodeSentByMediaDuringSession(
                session = session,
                media = media,
                recipient = "ada@example.com",
                reasons = listOf(EMAIL_CLAIM, PHONE_NUMBER_CLAIM),
                includesExpired = true,
            )
        } returns existingCode
        every { validationCodeManager.canBeRefreshed(existingCode) } returns false

        val result = manager.resendValidationCode(
            session = session,
            user = user,
            media = media,
        )

        assertEquals(false, result.resent)
        assertSame(existingCode, result.validationCode)
    }

    @Test
    fun `validateClaimsByCode - Validate claims`() = runTest {
        val user = mockk<User>()
        val session = mockk<OnGoingInteractiveFlowSession>()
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
        val session = mockk<OnGoingInteractiveFlowSession>()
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
        val session = mockk<OnGoingInteractiveFlowSession>()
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
        val session = mockk<OnGoingInteractiveFlowSession>()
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

    private fun stubCollectedClaims(
        session: OnGoingInteractiveFlowSession,
        userId: UUID,
        collectedClaims: List<CollectedClaim>
    ) {
        val oauth2 = mockk<InteractiveFlowSessionOAuth2> {
            every { consentedScopes } returns emptyList()
        }
        coEvery { oauth2Manager.fetchOAuth2(session) } returns oauth2
        coEvery { oauth2Manager.getClient(oauth2) } returns client
        coEvery {
            consentAwareCollectedClaimManager.findByUserIdAndCollectedInFlow(userId, client, emptyList())
        } returns collectedClaims
    }

    private val audience = Audience(id = AUDIENCE, tokenAudience = AUDIENCE)

    private val client = Client(
        id = "test-client",
        secret = null,
        audience = audience,
        allowedGrantTypes = emptySet(),
        authorizationFlow = null
    )

    private companion object {
        const val AUDIENCE = "test-audience"
    }
}
