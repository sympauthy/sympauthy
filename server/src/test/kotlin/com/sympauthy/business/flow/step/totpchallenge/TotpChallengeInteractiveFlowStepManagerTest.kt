package com.sympauthy.business.flow.step.totpchallenge

import com.sympauthy.business.audit.AuditFailure
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowSignInRecorder
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.mfa.TotpManager
import com.sympauthy.business.user.User
import com.sympauthy.platform.telemetry.AuthenticationMetrics
import com.sympauthy.platform.telemetry.AuthenticationMetrics.Companion.AUTHENTICATION_ATTEMPTS
import com.sympauthy.platform.telemetry.InMemoryMetrics
import com.sympauthy.platform.telemetry.attributes
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.util.*

@Suppress("unused")
@ExtendWith(MockKExtension::class)
class TotpChallengeInteractiveFlowStepManagerTest {

    @MockK
    lateinit var totpManager: TotpManager

    /**
     * The real manager behind a spy: whether the method's step is put after the selection is a function of the steps
     * the session carries, so the scenarios run it rather than stub an answer to it.
     */
    @SpyK
    var sessionManager = InteractiveFlowSessionManager(mockk(), mockk(), mockk(), mockk(), mockk(), mockk(), mockk())

    private val metrics = InMemoryMetrics()

    @SpyK
    var authenticationMetrics = AuthenticationMetrics(metrics.openTelemetry)

    @MockK(relaxed = true)
    lateinit var signInRecorder: InteractiveFlowSignInRecorder

    @InjectMockKs
    lateinit var manager: TotpChallengeInteractiveFlowStepManager

    private val user = mockk<User>()
    private val session = mockk<OnGoingInteractiveFlowSession>()

    @Test
    fun `validateTotpChallenge - Puts the TOTP challenge right after the selection it was answered from`() = runTest {
        val withStep = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns false }
        val updatedSession = mockk<OnGoingInteractiveFlowSession>()
        every { session.steps } returns listOf(
            InteractiveFlowStep.SIGN_IN,
            InteractiveFlowStep.MFA_CHALLENGE,
            InteractiveFlowStep.CLAIMS
        )
        coEvery { totpManager.isCodeValidForUser(user, "123456") } returns true
        coEvery {
            sessionManager.insertStepAfter(
                session,
                InteractiveFlowStep.TOTP_CHALLENGE,
                InteractiveFlowStep.MFA_CHALLENGE
            )
        } returns withStep
        coEvery { sessionManager.setMfaPassed(withStep) } returns updatedSession

        assertSame(updatedSession, manager.validateTotpChallenge(session, user, "123456"))
    }

    @Test
    fun `validateTotpChallenge - Puts no step where the session carries no selection`() = runTest {
        val updatedSession = mockk<OnGoingInteractiveFlowSession>()
        every { session.steps } returns listOf(InteractiveFlowStep.REAUTHENTICATION, InteractiveFlowStep.LINK_PROVIDER)
        every { session.mfaPassed } returns false
        coEvery { totpManager.isCodeValidForUser(user, "123456") } returns true
        coEvery { sessionManager.setMfaPassed(session) } returns updatedSession

        assertSame(updatedSession, manager.validateTotpChallenge(session, user, "123456"))

        coVerify(exactly = 0) { sessionManager.insertStepAfter(any(), any(), any()) }
    }

    @Test
    fun `validateTotpChallenge - Puts the TOTP challenge no second time where it already follows the selection`() =
        runTest {
            val updatedSession = mockk<OnGoingInteractiveFlowSession>()
            every { session.steps } returns listOf(
                InteractiveFlowStep.SIGN_IN,
                InteractiveFlowStep.MFA_CHALLENGE,
                InteractiveFlowStep.TOTP_CHALLENGE
            )
            every { session.mfaPassed } returns false
            coEvery { totpManager.isCodeValidForUser(user, "123456") } returns true
            coEvery { sessionManager.setMfaPassed(session) } returns updatedSession

            assertSame(updatedSession, manager.validateTotpChallenge(session, user, "123456"))

            coVerify(exactly = 0) { sessionManager.insertStepAfter(any(), any(), any()) }
        }

    @Test
    fun `validateTotpChallenge - Records a refused code as a refused second factor`() = runTest {
        every { user.id } returns UUID.randomUUID()
        coEvery { totpManager.isCodeValidForUser(user, "000000") } returns false

        assertThrows<BusinessException> { manager.validateTotpChallenge(session, user, "000000") }

        assertEquals(
            1,
            metrics.value(
                AUTHENTICATION_ATTEMPTS,
                attributes(
                    "method" to "totp",
                    "kind" to "second_factor",
                    "outcome" to "refused",
                    "error.type" to "flow.mfa.totp.challenge.invalid_code"
                )
            )
        )
    }

    @Test
    fun `validateTotpChallenge - Record a wrong code as a failed sign-in against the account`() = runTest {
        val userId = UUID.randomUUID()
        every { user.id } returns userId
        coEvery { totpManager.isCodeValidForUser(user, "000000") } returns false

        assertThrows<BusinessException> { manager.validateTotpChallenge(session, user, "000000") }

        coVerify { signInRecorder.recordFailedSignIn(session, userId, AuditFailure.INVALID_CREDENTIALS) }
    }

    @Test
    fun `validateTotpChallenge - Record no failed sign-in for a code left blank`() = runTest {
        assertThrows<BusinessException> { manager.validateTotpChallenge(session, user, " ") }

        coVerify(exactly = 0) { signInRecorder.recordFailedSignIn(any(), any(), any(), any()) }
    }

    @Test
    fun `validateTotpChallenge - Throws recoverable exception when code is null`() = runTest {
        val exception = assertThrows<BusinessException> {
            manager.validateTotpChallenge(session, user, null)
        }

        assertEquals("flow.mfa.totp.challenge.invalid_code", exception.detailsId)
        assertTrue(exception.recoverable)
        coVerify(exactly = 0) { totpManager.isCodeValidForUser(any(), any()) }
        coVerify(exactly = 0) { sessionManager.insertStepIfMissingAfter(any(), any(), any()) }
        coVerify(exactly = 0) { sessionManager.setMfaPassed(any()) }
    }

    @Test
    fun `validateTotpChallenge - Throws recoverable exception when code is blank`() = runTest {
        val exception = assertThrows<BusinessException> {
            manager.validateTotpChallenge(session, user, "")
        }

        assertEquals("flow.mfa.totp.challenge.invalid_code", exception.detailsId)
        assertTrue(exception.recoverable)
        coVerify(exactly = 0) { totpManager.isCodeValidForUser(any(), any()) }
        coVerify(exactly = 0) { sessionManager.insertStepIfMissingAfter(any(), any(), any()) }
        coVerify(exactly = 0) { sessionManager.setMfaPassed(any()) }
    }

    @Test
    fun `validateTotpChallenge - Throws recoverable exception when code does not match any enrollment`() = runTest {
        every { user.id } returns UUID.randomUUID()
        coEvery { totpManager.isCodeValidForUser(user, "000000") } returns false

        val exception = assertThrows<BusinessException> {
            manager.validateTotpChallenge(session, user, "000000")
        }

        assertEquals("flow.mfa.totp.challenge.invalid_code", exception.detailsId)
        assertTrue(exception.recoverable)
        coVerify(exactly = 0) { sessionManager.insertStepIfMissingAfter(any(), any(), any()) }
        coVerify(exactly = 0) { sessionManager.setMfaPassed(any()) }
    }
}
