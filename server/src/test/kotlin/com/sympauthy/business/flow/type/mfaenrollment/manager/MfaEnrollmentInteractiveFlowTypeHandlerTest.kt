package com.sympauthy.business.flow.type.mfaenrollment.manager

import com.sympauthy.business.flow.model.CancelledInteractiveFlowSession
import com.sympauthy.business.flow.model.CompletedInteractiveFlowSession
import com.sympauthy.business.flow.model.FailedInteractiveFlowSession
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PreparedTerminalEffect
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(MockKExtension::class)
class MfaEnrollmentInteractiveFlowTypeHandlerTest {

    private val handler = MfaEnrollmentInteractiveFlowTypeHandler()

    @Test
    fun `handsOffOnce - Hands the end-user back on every request reaching the completed session`() {
        assertFalse(handler.handsOffOnce)
    }

    @Test
    fun `prepareTerminalEffect - Has no effect beyond its steps' writes`() = runTest {
        assertEquals(PreparedTerminalEffect.None, handler.prepareTerminalEffect(mockk<OnGoingInteractiveFlowSession>()))
    }

    @Test
    fun `debugInformation - Answers nothing for a session with no user and no attached record`() = runTest {
        assertTrue(handler.debugInformation(mockk<OnGoingInteractiveFlowSession>()).isEmpty())
    }

    @Test
    fun `debugInformation - Answers nothing for a session that reached a terminal status`() = runTest {
        assertTrue(handler.debugInformation(mockk<CompletedInteractiveFlowSession>()).isEmpty())
        assertTrue(handler.debugInformation(mockk<CancelledInteractiveFlowSession>()).isEmpty())
        assertTrue(handler.debugInformation(mockk<FailedInteractiveFlowSession>()).isEmpty())
    }
}
