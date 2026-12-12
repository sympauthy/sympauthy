package com.sympauthy.business.flow.step.passkeychallenge

import com.sympauthy.business.audit.AuditAuthFactor
import com.sympauthy.business.audit.AuditFailure
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowSignInRecorder
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.passkey.InteractiveFlowSessionPasskeyManager
import com.sympauthy.business.mfa.Passkey
import com.sympauthy.business.mfa.PasskeyAssertion
import com.sympauthy.business.mfa.PasskeyManager
import com.sympauthy.business.user.User
import com.sympauthy.platform.telemetry.AuthenticationMetrics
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
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class PasskeyChallengeInteractiveFlowStepManagerTest {

    @MockK
    lateinit var sessionPasskeyManager: InteractiveFlowSessionPasskeyManager

    @MockK
    lateinit var passkeyManager: PasskeyManager

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @SpyK
    var authenticationMetrics = AuthenticationMetrics(OpenTelemetry.noop())

    @MockK(relaxed = true)
    lateinit var signInRecorder: InteractiveFlowSignInRecorder

    @InjectMockKs
    lateinit var manager: PasskeyChallengeInteractiveFlowStepManager

    private val userId = UUID.randomUUID()
    private val user = mockk<User> { every { id } returns userId }
    private val session = mockk<OnGoingInteractiveFlowSession>()

    private fun passkeyOf(holderId: UUID) = Passkey(
        id = UUID.randomUUID(),
        userId = holderId,
        credentialId = byteArrayOf(1, 2),
        attestedCredentialData = ByteArray(64),
        attachment = null,
        creationDate = LocalDateTime.now()
    )

    private val assertion = PasskeyAssertion(
        credentialId = byteArrayOf(1, 2),
        clientDataJson = ByteArray(8),
        authenticatorData = ByteArray(37),
        signature = ByteArray(64),
        userHandle = null
    )

    @Test
    fun `validatePasskeyChallenge - Passes the second factor and puts the passkey step after the selection`() =
        runTest {
            val passkey = passkeyOf(userId)
            val withStep = mockk<OnGoingInteractiveFlowSession>()
            val passed = mockk<OnGoingInteractiveFlowSession>()
            every { sessionPasskeyManager.checkEnabled() } returns Unit
            coEvery { passkeyManager.findByCredentialIdOrNull(assertion.credentialId) } returns passkey
            coEvery { sessionPasskeyManager.verifyAssertion(session, passkey, assertion) } returns true
            coEvery {
                sessionManager.insertStepIfMissingAfter(
                    session, InteractiveFlowStep.PASSKEY_CHALLENGE, InteractiveFlowStep.MFA_CHALLENGE
                )
            } returns withStep
            coEvery { sessionManager.setMfaPassed(withStep) } returns passed

            assertSame(passed, manager.validatePasskeyChallenge(session, user, assertion))
        }

    @Test
    fun `validatePasskeyChallenge - Refuses a passkey of another account and records it against this one`() =
        runTest {
            every { sessionPasskeyManager.checkEnabled() } returns Unit
            coEvery { passkeyManager.findByCredentialIdOrNull(assertion.credentialId) } returns
                passkeyOf(UUID.randomUUID())

            val exception = assertThrows<BusinessException> {
                manager.validatePasskeyChallenge(session, user, assertion)
            }

            assertEquals("flow.passkey.challenge.invalid", exception.detailsId)
            coVerify {
                signInRecorder.recordFailedSignIn(
                    session, userId, AuditFailure.INVALID_CREDENTIALS, null, AuditAuthFactor.WEBAUTHN
                )
            }
            coVerify(exactly = 0) { sessionPasskeyManager.verifyAssertion(any(), any(), any()) }
        }

    @Test
    fun `validatePasskeyChallenge - Refuses a signature that does not verify and records it`() = runTest {
        val passkey = passkeyOf(userId)
        every { sessionPasskeyManager.checkEnabled() } returns Unit
        coEvery { passkeyManager.findByCredentialIdOrNull(assertion.credentialId) } returns passkey
        coEvery { sessionPasskeyManager.verifyAssertion(session, passkey, assertion) } returns false

        val exception = assertThrows<BusinessException> { manager.validatePasskeyChallenge(session, user, assertion) }

        assertEquals("flow.passkey.challenge.invalid", exception.detailsId)
        coVerify {
            signInRecorder.recordFailedSignIn(
                session, userId, AuditFailure.INVALID_CREDENTIALS, null, AuditAuthFactor.WEBAUTHN
            )
        }
        coVerify(exactly = 0) { sessionManager.setMfaPassed(any()) }
    }

    @Test
    fun `validatePasskeyChallenge - Refuses a passkey the server does not hold and records nothing`() = runTest {
        every { sessionPasskeyManager.checkEnabled() } returns Unit
        coEvery { passkeyManager.findByCredentialIdOrNull(assertion.credentialId) } returns null

        val exception = assertThrows<BusinessException> { manager.validatePasskeyChallenge(session, user, assertion) }

        assertEquals("flow.passkey.challenge.invalid", exception.detailsId)
        coVerify(exactly = 0) { signInRecorder.recordFailedSignIn(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `validatePasskeyChallenge - Refuses while passkeys are disabled and records nothing`() = runTest {
        every { sessionPasskeyManager.checkEnabled() } throws
            recoverableBusinessExceptionOf("flow.passkey.disabled", "description.flow.passkey.disabled")

        val exception = assertThrows<BusinessException> { manager.validatePasskeyChallenge(session, user, assertion) }

        assertEquals("flow.passkey.disabled", exception.detailsId)
        coVerify(exactly = 0) { passkeyManager.findByCredentialIdOrNull(any()) }
        coVerify(exactly = 0) { signInRecorder.recordFailedSignIn(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `getRequestOptions - Asks for the passkeys of the account alone`() = runTest {
        val passkeys = listOf(passkeyOf(userId))
        every { sessionPasskeyManager.checkEnabled() } returns Unit
        coEvery { passkeyManager.findByUserId(userId) } returns passkeys
        coEvery { sessionPasskeyManager.getRequestOptions(session, passkeys) } returns mockk()

        manager.getRequestOptions(session, user)

        coVerify { sessionPasskeyManager.getRequestOptions(session, passkeys) }
    }
}
