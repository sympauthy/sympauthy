package com.sympauthy.business.flow.step.totpchallenge.manager

import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.CancelledInteractiveFlowSession
import com.sympauthy.business.flow.model.DebugInformation
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PreparedUndo
import io.mockk.coEvery
import io.mockk.every
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime

@ExtendWith(MockKExtension::class)
class TotpChallengeInteractiveFlowStepHandlerTest {

    private val sessionManager = mockk<InteractiveFlowSessionManager>()

    private val handler = TotpChallengeInteractiveFlowStepHandler(sessionManager)

    @Test
    fun `prepareUndo - Has the challenge asked again`() = runTest {
        val passed = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns true }
        val unpassed = mockk<OnGoingInteractiveFlowSession>()
        coEvery { sessionManager.unsetMfaPassed(passed) } returns unpassed

        val undo = handler.prepareUndo(passed) as PreparedUndo.Apply

        assertSame(unpassed, undo.apply(passed))
    }

    @Test
    fun `prepareUndo - Passes over a challenge not passed`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns false }

        assertEquals(PreparedUndo.Pass, handler.prepareUndo(session))
    }

    @Test
    fun `nextPageOrNull - Presents the TOTP challenge page while MFA is not passed`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns false }

        assertEquals(InteractiveFlowStepPage.MfaTotpChallenge, handler.nextPageOrNull(session))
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
            handler.debugInformation(mockk<CancelledInteractiveFlowSession>())
        )
    }
}
