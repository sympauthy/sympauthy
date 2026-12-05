package com.sympauthy.business.flow.step.totpchallenge.manager

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.mfa.manager.TotpManager
import com.sympauthy.business.user.model.User
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics.Companion.AUTHENTICATION_ATTEMPTS
import com.sympauthy.platform.monitoring.telemetry.manager.InMemoryMetrics
import com.sympauthy.platform.monitoring.telemetry.manager.attributes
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

@Suppress("unused")
@ExtendWith(MockKExtension::class)
class InteractiveFlowSessionTotpChallengeManagerTest {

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

    @InjectMockKs
    lateinit var manager: InteractiveFlowSessionTotpChallengeManager

    private val user = mockk<User>()
    private val session = mockk<OnGoingInteractiveFlowSession>()

    @Test
    fun `validateTotpChallenge - Puts the TOTP challenge right after the selection it was answered from`() = runTest {
        val withStep = mockk<OnGoingInteractiveFlowSession>()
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
            coEvery { totpManager.isCodeValidForUser(user, "123456") } returns true
            coEvery { sessionManager.setMfaPassed(session) } returns updatedSession

            assertSame(updatedSession, manager.validateTotpChallenge(session, user, "123456"))

            coVerify(exactly = 0) { sessionManager.insertStepAfter(any(), any(), any()) }
        }

    @Test
    fun `validateTotpChallenge - Records a refused code as a refused second factor`() = runTest {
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
