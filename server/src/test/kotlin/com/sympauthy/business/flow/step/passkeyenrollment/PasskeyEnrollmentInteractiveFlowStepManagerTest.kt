package com.sympauthy.business.flow.step.passkeyenrollment

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.passkey.InteractiveFlowSessionPasskeyManager
import com.sympauthy.business.mfa.PasskeyRegistration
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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(MockKExtension::class)
class PasskeyEnrollmentInteractiveFlowStepManagerTest {

    @MockK
    lateinit var passkeyManager: InteractiveFlowSessionPasskeyManager

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @SpyK
    var authenticationMetrics = AuthenticationMetrics(OpenTelemetry.noop())

    @InjectMockKs
    lateinit var manager: PasskeyEnrollmentInteractiveFlowStepManager

    private val user = mockk<User>()
    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val registration = mockk<PasskeyRegistration>()

    @Test
    fun `register - Passes the second factor and puts the passkey step after the selection`() = runTest {
        val withStep = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns false }
        val passed = mockk<OnGoingInteractiveFlowSession>()
        every { passkeyManager.checkEnabled() } returns Unit
        coEvery { passkeyManager.register(session, user, registration) } returns mockk()
        coEvery {
            sessionManager.insertStepIfMissingAfter(
                session, InteractiveFlowStep.PASSKEY_ENROLLMENT, InteractiveFlowStep.MFA_ENROLLMENT
            )
        } returns withStep
        coEvery { sessionManager.setMfaPassed(withStep) } returns passed

        assertSame(passed, manager.register(session, user, registration))
    }

    @Test
    fun `register - Keeps the moment the second factor passed when the passkey is the second method`() = runTest {
        val withStep = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns true }
        every { passkeyManager.checkEnabled() } returns Unit
        coEvery { passkeyManager.register(session, user, registration) } returns mockk()
        coEvery { sessionManager.insertStepIfMissingAfter(session, any(), any()) } returns withStep

        assertSame(withStep, manager.register(session, user, registration))

        coVerify(exactly = 0) { sessionManager.setMfaPassed(any()) }
    }

    @Test
    fun `register - Refuses a registration that does not verify, leaving the session as it was`() = runTest {
        every { passkeyManager.checkEnabled() } returns Unit
        coEvery { passkeyManager.register(session, user, registration) } returns null

        val exception = assertThrows<BusinessException> { manager.register(session, user, registration) }

        assertEquals("flow.passkey.enrollment.invalid", exception.detailsId)
        assertTrue(exception.recoverable)
        coVerify(exactly = 0) { sessionManager.insertStepIfMissingAfter(any(), any(), any()) }
        coVerify(exactly = 0) { sessionManager.setMfaPassed(any()) }
    }
}
