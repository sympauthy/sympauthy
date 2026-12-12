package com.sympauthy.business.flow.step.totpenrollment

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.mfa.MfaAccountLabelResolver
import com.sympauthy.business.mfa.TotpEnrollment
import com.sympauthy.business.mfa.TotpManager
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
class TotpEnrollmentInteractiveFlowStepManagerTest {

    @MockK
    lateinit var totpManager: TotpManager

    /**
     * The real manager behind a spy: whether the method's step is put after the selection is a function of the steps
     * the session carries, so the scenarios run it rather than stub an answer to it.
     */
    @SpyK
    var sessionManager = InteractiveFlowSessionManager(mockk(), mockk(), mockk(), mockk(), mockk(), mockk(), mockk())

    @MockK
    lateinit var labelResolver: MfaAccountLabelResolver

    @SpyK
    var authenticationMetrics = AuthenticationMetrics(OpenTelemetry.noop())

    @InjectMockKs
    lateinit var manager: TotpEnrollmentInteractiveFlowStepManager

    private val userId = UUID.randomUUID()
    private val user = mockk<User> { every { id } returns userId }
    private val session = mockk<OnGoingInteractiveFlowSession>()

    @Test
    fun `getEnrollmentData - Names the server and the account, builds the otpauth uri and returns the base32 secret`() =
        runTest {
            val enrollment = enrollment()
            coEvery { totpManager.getOrInitiatePendingEnrollment(user, session) } returns enrollment
            every { labelResolver.resolveIssuer() } returns "auth.example.com"
            coEvery { labelResolver.resolveAccount(user) } returns "alice@example.com"
            every {
                totpManager.buildOtpauthUri("auth.example.com", "alice@example.com", enrollment.secret)
            } returns "otpauth://totp/stub"
            every { totpManager.encodeSecretToBase32(enrollment.secret) } returns "BASE32SECRET"

            val data = manager.getEnrollmentData(session, user)

            assertEquals(enrollment, data.enrollment)
            assertEquals("otpauth://totp/stub", data.uri)
            assertEquals("BASE32SECRET", data.secret)
        }

    @Test
    fun `confirmEnrollment - Puts the TOTP enrollment right after the selection it was confirmed from`() = runTest {
        val withStep = mockk<OnGoingInteractiveFlowSession>()
        val updatedSession = mockk<OnGoingInteractiveFlowSession>()
        every { session.steps } returns listOf(
            InteractiveFlowStep.SIGN_UP,
            InteractiveFlowStep.MFA_ENROLLMENT,
            InteractiveFlowStep.CLAIMS
        )
        givenTheEnrollmentIsConfirmed()
        coEvery {
            sessionManager.insertStepAfter(
                session,
                InteractiveFlowStep.TOTP_ENROLLMENT,
                InteractiveFlowStep.MFA_ENROLLMENT
            )
        } returns withStep
        every { withStep.mfaPassed } returns false
        coEvery { sessionManager.setMfaPassed(withStep) } returns updatedSession

        assertSame(updatedSession, manager.confirmEnrollment(session, user, "123456"))
    }

    @Test
    fun `confirmEnrollment - Puts no step where the session carries no selection`() = runTest {
        val updatedSession = mockk<OnGoingInteractiveFlowSession>()
        every { session.steps } returns listOf(InteractiveFlowStep.CONFIRM)
        every { session.mfaPassed } returns false
        givenTheEnrollmentIsConfirmed()
        coEvery { sessionManager.setMfaPassed(session) } returns updatedSession

        assertSame(updatedSession, manager.confirmEnrollment(session, user, "123456"))

        coVerify(exactly = 0) { sessionManager.insertStepAfter(any(), any(), any()) }
    }

    @Test
    fun `confirmEnrollment - Puts the TOTP enrollment no second time where it already follows the selection`() =
        runTest {
            val updatedSession = mockk<OnGoingInteractiveFlowSession>()
            every { session.steps } returns listOf(
                InteractiveFlowStep.CONFIRM,
                InteractiveFlowStep.MFA_ENROLLMENT,
                InteractiveFlowStep.TOTP_ENROLLMENT
            )
            every { session.mfaPassed } returns false
            givenTheEnrollmentIsConfirmed()
            coEvery { sessionManager.setMfaPassed(session) } returns updatedSession

            assertSame(updatedSession, manager.confirmEnrollment(session, user, "123456"))

            coVerify(exactly = 0) { sessionManager.insertStepAfter(any(), any(), any()) }
        }

    @Test
    fun `confirmEnrollment - throws when there is no pending enrollment`() = runTest {
        coEvery { totpManager.findPendingEnrollmentOrNull(user, session) } returns null

        val exception = assertThrows<BusinessException> {
            manager.confirmEnrollment(session, user, "123456")
        }
        assertEquals("flow.mfa.totp.enroll.no_pending_enrollment", exception.detailsId)
        coVerify(exactly = 0) { sessionManager.insertStepIfMissingAfter(any(), any(), any()) }
        coVerify(exactly = 0) { sessionManager.setMfaPassed(any()) }
    }

    @Test
    fun `confirmEnrollment - throws when the submitted code is invalid`() = runTest {
        val pending = enrollment()
        coEvery { totpManager.findPendingEnrollmentOrNull(user, session) } returns pending
        coEvery { totpManager.confirmEnrollment(pending, "000000") } returns null

        val exception = assertThrows<BusinessException> {
            manager.confirmEnrollment(session, user, "000000")
        }
        assertEquals("flow.mfa.totp.enroll.invalid_code", exception.detailsId)
        coVerify(exactly = 0) { sessionManager.insertStepIfMissingAfter(any(), any(), any()) }
        coVerify(exactly = 0) { sessionManager.setMfaPassed(any()) }
    }

    @Test
    fun `confirmEnrollment - throws when no code is submitted`() = runTest {
        coEvery { totpManager.findPendingEnrollmentOrNull(user, session) } returns enrollment()

        val exception = assertThrows<BusinessException> {
            manager.confirmEnrollment(session, user, null)
        }
        assertEquals("flow.mfa.totp.enroll.invalid_code", exception.detailsId)
        coVerify(exactly = 0) { totpManager.confirmEnrollment(any(), any()) }
        coVerify(exactly = 0) { sessionManager.setMfaPassed(any()) }
    }

    @Test
    fun `confirmEnrollment - throws when the submitted code is blank`() = runTest {
        coEvery { totpManager.findPendingEnrollmentOrNull(user, session) } returns enrollment()

        val exception = assertThrows<BusinessException> {
            manager.confirmEnrollment(session, user, " ")
        }
        assertEquals("flow.mfa.totp.enroll.invalid_code", exception.detailsId)
        coVerify(exactly = 0) { totpManager.confirmEnrollment(any(), any()) }
        coVerify(exactly = 0) { sessionManager.setMfaPassed(any()) }
    }

    private fun givenTheEnrollmentIsConfirmed() {
        val pending = enrollment()
        coEvery { totpManager.findPendingEnrollmentOrNull(user, session) } returns pending
        coEvery { totpManager.confirmEnrollment(pending, "123456") } returns
                pending.copy(confirmedDate = LocalDateTime.now())
    }

    private fun enrollment() = TotpEnrollment(
        id = UUID.randomUUID(),
        userId = userId,
        secret = byteArrayOf(1, 2, 3),
        creationDate = LocalDateTime.now(),
        confirmedDate = null
    )

    @Test
    fun `confirmEnrollment - Keeps the moment the second factor passed when a second method is enrolled`() = runTest {
        val withStep = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns true }
        every { session.steps } returns listOf(
            InteractiveFlowStep.SIGN_UP,
            InteractiveFlowStep.MFA_ENROLLMENT,
            InteractiveFlowStep.PASSKEY_ENROLLMENT
        )
        givenTheEnrollmentIsConfirmed()
        coEvery {
            sessionManager.insertStepAfter(
                session,
                InteractiveFlowStep.TOTP_ENROLLMENT,
                InteractiveFlowStep.MFA_ENROLLMENT
            )
        } returns withStep

        assertSame(withStep, manager.confirmEnrollment(session, user, "123456"))

        coVerify(exactly = 0) { sessionManager.setMfaPassed(any()) }
    }
}
