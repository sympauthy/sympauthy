package com.sympauthy.business.flow.step.passwordreset.manager

import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.DebugInformation
import com.sympauthy.business.flow.model.FailedInteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PreparedUndo
import com.sympauthy.business.flow.step.passwordreset.model.InteractiveFlowSessionStepPasswordReset
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class PasswordResetInteractiveFlowStepHandlerTest {

    @MockK
    lateinit var passwordResetManager: PasswordResetInteractiveFlowStepManager

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @InjectMockKs
    lateinit var handler: PasswordResetInteractiveFlowStepHandler

    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val userId = UUID.randomUUID()
    private val requestedDate = LocalDateTime.of(2026, 11, 15, 9, 50)

    private fun reset(userId: UUID? = this.userId) = InteractiveFlowSessionStepPasswordReset(
        sessionId = UUID.randomUUID(),
        login = "person@example.com",
        userId = userId,
        requestedDate = requestedDate
    )

    @Test
    fun `nextPageOrNull - Presents the reset page while the session holds no reset`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns null

        assertEquals(InteractiveFlowStepPage.ResetPassword, handler.nextPageOrNull(session))
    }

    @Test
    fun `nextPageOrNull - Is settled once an identifier is submitted`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset()
        every { session.reopenedStep } returns null

        assertNull(handler.nextPageOrNull(session))
    }

    @Test
    fun `nextPageOrNull - Is settled once an identifier no code went to is submitted`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset(userId = null)
        every { session.reopenedStep } returns null

        assertNull(handler.nextPageOrNull(session))
    }

    @Test
    fun `nextPageOrNull - Presents the reset page again where the end-user went back to it`() =
        runTest {
            coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset()
            every { session.reopenedStep } returns InteractiveFlowStep.PASSWORD_RESET
            every { session.userId } returns null
            every { session.steps } returns PasswordResetInteractiveFlowStepManager.RESET_STEPS

            assertEquals(InteractiveFlowStepPage.ResetPassword, handler.nextPageOrNull(session))
        }

    @Test
    fun `nextPageOrNull - Is settled where the session gone back to the reset was given an account another way`() =
        runTest {
            coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset()
            every { session.reopenedStep } returns InteractiveFlowStep.PASSWORD_RESET
            every { session.userId } returns userId

            assertNull(handler.nextPageOrNull(session))
        }

    @Test
    fun `prepareUndo - Has the reset wait for an identifier again`() = runTest {
        every { session.userId } returns null
        every { session.steps } returns PasswordResetInteractiveFlowStepManager.RESET_STEPS
        val reopened = mockk<OnGoingInteractiveFlowSession>()
        coEvery { sessionManager.setReopenedStep(session, InteractiveFlowStep.PASSWORD_RESET) } returns reopened

        val undo = handler.prepareUndo(session) as PreparedUndo.Apply

        assertSame(reopened, undo.apply(session))
    }

    @Test
    fun `prepareUndo - Passes where the session was given an account another way`() = runTest {
        every { session.userId } returns userId

        assertEquals(PreparedUndo.Pass, handler.prepareUndo(session))
    }

    @Test
    fun `prepareUndo - Passes where a re-authentication names the account the session is for`() = runTest {
        every { session.userId } returns null
        every { session.steps } returns listOf(
            InteractiveFlowStep.REAUTHENTICATION,
            InteractiveFlowStep.LINK_PROVIDER,
            InteractiveFlowStep.PASSWORD_RESET
        )

        assertEquals(PreparedUndo.Pass, handler.prepareUndo(session))
    }

    @Test
    fun `prepareWithdrawal - Withdraws the reset the session carries`() = runTest {
        val withdrawn = mockk<OnGoingInteractiveFlowSession>()
        every { session.steps } returns PasswordResetInteractiveFlowStepManager.RESET_STEPS
        coEvery { passwordResetManager.withdrawReset(session) } returns withdrawn

        assertSame(withdrawn, handler.prepareWithdrawal(session)?.apply(session))
    }

    @Test
    fun `prepareWithdrawal - Withdraws nothing while the session carries no reset`() = runTest {
        every { session.steps } returns listOf(InteractiveFlowStep.SIGN_IN)

        assertNull(handler.prepareWithdrawal(session))
    }

    @Test
    fun `debugInformation - Names the account a code went to and when it was asked for`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset()

        val information = handler.debugInformation(session)

        assertEquals(
            listOf(
                DebugInformation.Text("code_sent_to_user_id", userId.toString()),
                DebugInformation.Date("requested_at", requestedDate)
            ),
            information
        )
        // Not the identifier typed, which may be somebody else's address.
        assertTrue(information.none { it.value == "person@example.com" })
    }

    @Test
    fun `debugInformation - Emits every code with no value when the session carries no reset`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns null

        val information = handler.debugInformation(session)

        assertEquals(listOf("code_sent_to_user_id", "requested_at"), information.map { it.code })
        assertTrue(information.all { it.value == null })
    }

    @Test
    fun `debugInformation - Answers for a session that has no user and reached a terminal status`() = runTest {
        val failed = mockk<FailedInteractiveFlowSession>()
        coEvery { passwordResetManager.fetchPasswordResetOrNull(failed) } returns null

        val information = handler.debugInformation(failed)

        assertEquals(listOf("code_sent_to_user_id", "requested_at"), information.map { it.code })
        assertTrue(information.all { it.value == null })
    }
}
