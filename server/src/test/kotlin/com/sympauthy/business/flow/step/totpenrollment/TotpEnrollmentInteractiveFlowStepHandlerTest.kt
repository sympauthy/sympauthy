package com.sympauthy.business.flow.step.totpenrollment

import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.FailedInteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.PreparedUndo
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
    fun `prepareUndo - Stop at an enrollment confirmed`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns true }

        assertEquals(PreparedUndo.Stop, handler.prepareUndo(session))
    }

    @Test
    fun `prepareUndo - Pass over an enrollment not confirmed`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns false }

        assertEquals(PreparedUndo.Pass, handler.prepareUndo(session))
    }

    @Test
    fun `nextPageOrNull - Present the TOTP enrollment page while MFA is not passed`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns false }

        assertEquals(InteractiveFlowStepPage.MfaTotpEnroll, handler.nextPageOrNull(session, mockk()))
    }

    @Test
    fun `nextPageOrNull - Be settled once MFA is passed`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns true }

        assertNull(handler.nextPageOrNull(session, mockk()))
    }

    @Test
    fun `debugInformation - Name when this session passed MFA`() = runTest {
        val mfaPassedDate = LocalDateTime.now()
        val session = mockk<OnGoingInteractiveFlowSession> { every { this@mockk.mfaPassedDate } returns mfaPassedDate }

        assertEquals(
            listOf(DebugInformation.Date("mfa_passed_at", mfaPassedDate)),
            handler.debugInformation(session)
        )
    }

    @Test
    fun `debugInformation - Answer for a session with no user that has not passed MFA`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> { every { mfaPassedDate } returns null }

        assertEquals(listOf(DebugInformation.Date("mfa_passed_at", null)), handler.debugInformation(session))
    }

    @Test
    fun `debugInformation - Answer for a session that reached a terminal status`() = runTest {
        assertEquals(
            listOf(DebugInformation.Date("mfa_passed_at", null)),
            handler.debugInformation(mockk<FailedInteractiveFlowSession>())
        )
    }
}
