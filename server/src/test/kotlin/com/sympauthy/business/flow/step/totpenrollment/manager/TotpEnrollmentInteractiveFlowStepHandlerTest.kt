package com.sympauthy.business.flow.step.totpenrollment.manager

import com.sympauthy.business.flow.model.DebugInformation
import com.sympauthy.business.flow.model.FailedInteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PreparedUndo
import io.mockk.every
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime

@ExtendWith(MockKExtension::class)
class TotpEnrollmentInteractiveFlowStepHandlerTest {

    private val handler = TotpEnrollmentInteractiveFlowStepHandler()

    @Test
    fun `prepareUndo - Stops at an enrollment confirmed`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns true }

        assertEquals(PreparedUndo.Stop, handler.prepareUndo(session))
    }

    @Test
    fun `prepareUndo - Passes over an enrollment not confirmed`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns false }

        assertEquals(PreparedUndo.Pass, handler.prepareUndo(session))
    }

    @Test
    fun `nextPageOrNull - Presents the TOTP enrollment page while MFA is not passed`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns false }

        assertEquals(InteractiveFlowStepPage.MfaTotpEnroll, handler.nextPageOrNull(session))
    }

    @Test
    fun `nextPageOrNull - Is settled once MFA is passed`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns true }

        assertNull(handler.nextPageOrNull(session))
    }

    @Test
    fun `debugInformation - Names when this session passed MFA`() = runTest {
        val mfaPassedDate = LocalDateTime.now()
        val session = mockk<OnGoingInteractiveFlowSession> { every { this@mockk.mfaPassedDate } returns mfaPassedDate }

        assertEquals(
            listOf(DebugInformation.Date("mfa_passed_at", mfaPassedDate)),
            handler.debugInformation(session)
        )
    }

    @Test
    fun `debugInformation - Answers for a session with no user that has not passed MFA`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> { every { mfaPassedDate } returns null }

        assertEquals(listOf(DebugInformation.Date("mfa_passed_at", null)), handler.debugInformation(session))
    }

    @Test
    fun `debugInformation - Answers for a session that reached a terminal status`() = runTest {
        assertEquals(
            listOf(DebugInformation.Date("mfa_passed_at", null)),
            handler.debugInformation(mockk<FailedInteractiveFlowSession>())
        )
    }
}
