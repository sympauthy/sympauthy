package com.sympauthy.business.flow.step.mfaenrollment.manager

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.mfa.model.AvailableMfaMethod
import com.sympauthy.business.flow.mfa.model.MfaAutoRedirect
import com.sympauthy.business.flow.mfa.model.MfaMethodSelection
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.InteractiveFlowType
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.mfa.manager.TotpManager
import com.sympauthy.business.mfa.model.MfaMethodType
import com.sympauthy.config.model.EnabledMfaConfig
import com.sympauthy.config.model.MfaConfig
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.util.*

@ExtendWith(MockKExtension::class)
class InteractiveFlowSessionMfaEnrollmentManagerTest {

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var totpManager: TotpManager

    private val userId = UUID.randomUUID()
    private val session = mockk<OnGoingInteractiveFlowSession>()

    private fun managerWith(mfaConfig: MfaConfig) = InteractiveFlowSessionMfaEnrollmentManager(
        sessionManager = sessionManager,
        uncheckedMfaConfig = mfaConfig,
        totpManager = totpManager
    )

    private val optionalMfa = EnabledMfaConfig(totp = true, required = false)
    private val requiredMfa = EnabledMfaConfig(totp = true, required = true)

    @Test
    fun `getEnrollmentRoutingResult - optional and not standalone - offers TOTP enrollment with skip`() = runTest {
        val manager = managerWith(optionalMfa)
        every { session.flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE

        val result = manager.getEnrollmentRoutingResult(session)

        assertEquals(
            MfaMethodSelection(
                methods = listOf(
                    AvailableMfaMethod(type = MfaMethodType.TOTP, page = InteractiveFlowStepPage.MfaTotpEnroll)
                ),
                skippable = true
            ),
            result
        )
    }

    @Test
    fun `getEnrollmentRoutingResult - required - auto-redirects to TOTP enrollment`() = runTest {
        val manager = managerWith(requiredMfa)

        val result = manager.getEnrollmentRoutingResult(session)

        assertEquals(MfaAutoRedirect(InteractiveFlowStepPage.MfaTotpEnroll), result)
    }

    @Test
    fun `getEnrollmentRoutingResult - standalone - auto-redirects to TOTP enrollment`() = runTest {
        val manager = managerWith(optionalMfa)
        every { session.flowType } returns InteractiveFlowType.MFA_ENROLLMENT

        val result = manager.getEnrollmentRoutingResult(session)

        assertEquals(MfaAutoRedirect(InteractiveFlowStepPage.MfaTotpEnroll), result)
    }

    @Test
    fun `isEnrollmentSkippable - false when MFA is required`() = runTest {
        val manager = managerWith(requiredMfa)

        assertFalse(manager.isEnrollmentSkippable(session))
    }

    @Test
    fun `isEnrollmentSkippable - false for a standalone enrollment`() = runTest {
        val manager = managerWith(optionalMfa)
        every { session.flowType } returns InteractiveFlowType.MFA_ENROLLMENT

        assertFalse(manager.isEnrollmentSkippable(session))
    }

    @Test
    fun `isEnrollmentSkippable - true when optional and not standalone`() = runTest {
        val manager = managerWith(optionalMfa)
        every { session.flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE

        assertTrue(manager.isEnrollmentSkippable(session))
    }

    @Test
    fun `skipMfa - Sets mfaPassed and returns updated session when optional and not enrolled`() = runTest {
        val manager = managerWith(optionalMfa)
        val updatedSession = mockk<OnGoingInteractiveFlowSession>()

        every { session.flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        every { session.userId } returns userId
        coEvery { totpManager.findConfirmedEnrollments(userId) } returns emptyList()
        coEvery { sessionManager.setMfaPassed(session) } returns updatedSession

        assertSame(updatedSession, manager.skipMfa(session))
    }

    @Test
    fun `skipMfa - Throws when MFA is required`() = runTest {
        val manager = managerWith(requiredMfa)

        val exception = assertThrows<BusinessException> { manager.skipMfa(session) }

        assertEquals("flow.mfa.skip.not_allowed", exception.detailsId)
        assertFalse(exception.recoverable)
        coVerify(exactly = 0) { sessionManager.setMfaPassed(any()) }
    }

    @Test
    fun `skipMfa - Throws for a standalone enrollment`() = runTest {
        val manager = managerWith(optionalMfa)
        every { session.flowType } returns InteractiveFlowType.MFA_ENROLLMENT

        val exception = assertThrows<BusinessException> { manager.skipMfa(session) }

        assertEquals("flow.mfa.skip.not_allowed_standalone", exception.detailsId)
        assertFalse(exception.recoverable)
        coVerify(exactly = 0) { sessionManager.setMfaPassed(any()) }
    }

    @Test
    fun `skipMfa - Throws when optional but user is enrolled`() = runTest {
        val manager = managerWith(optionalMfa)

        every { session.flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        every { session.userId } returns userId
        coEvery { totpManager.findConfirmedEnrollments(userId) } returns listOf(mockk())

        val exception = assertThrows<BusinessException> { manager.skipMfa(session) }

        assertEquals("flow.mfa.skip.not_allowed_when_enrolled", exception.detailsId)
        assertFalse(exception.recoverable)
        coVerify(exactly = 0) { sessionManager.setMfaPassed(any()) }
    }
}
