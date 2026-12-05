package com.sympauthy.business.flow.step.signin.manager

import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.mfa.manager.InteractiveFlowSessionMfaManager
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PreparedUndo
import com.sympauthy.business.flow.step.passwordreset.manager.PasswordResetInteractiveFlowStepManager
import com.sympauthy.business.flow.step.passwordreset.model.InteractiveFlowSessionStepPasswordReset
import com.sympauthy.business.flow.step.reauthentication.manager.ReauthenticationInteractiveFlowStepManager
import com.sympauthy.business.user.manager.ProvisionalAccountManager
import io.mockk.coEvery
import io.mockk.coJustRun
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.UUID

@ExtendWith(MockKExtension::class)
class AccountEstablishingStepUndoerTest {

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var mfaManager: InteractiveFlowSessionMfaManager

    @MockK
    lateinit var passwordResetManager: PasswordResetInteractiveFlowStepManager

    @MockK
    lateinit var reauthenticationManager: ReauthenticationInteractiveFlowStepManager

    @MockK
    lateinit var provisionalAccountManager: ProvisionalAccountManager

    @InjectMockKs
    lateinit var undoer: AccountEstablishingStepUndoer

    private val userId = UUID.randomUUID()

    private fun session(
        signedUp: Boolean = false,
        steps: List<InteractiveFlowStep> = listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.CLAIMS)
    ) = mockk<OnGoingInteractiveFlowSession> {
        every { userId } returns this@AccountEstablishingStepUndoerTest.userId
        every { this@mockk.signedUp } returns signedUp
        every { this@mockk.steps } returns steps
    }

    @Test
    fun `prepareUndo - Unsets the account signed in to after the second factor that followed it`() = runTest {
        val session = session()
        val withoutSecondFactor = mockk<OnGoingInteractiveFlowSession>()
        val signedOut = mockk<OnGoingInteractiveFlowSession>()
        coEvery { mfaManager.withdrawSecondFactor(session) } returns withoutSecondFactor
        coEvery { sessionManager.unsetAuthenticatedUserId(withoutSecondFactor) } returns signedOut

        val undo = undoer.prepareUndo(session) as PreparedUndo.Apply

        assertSame(signedOut, undo.apply(session))
        coVerify(exactly = 0) { provisionalAccountManager.discard(any(), any()) }
    }

    @Test
    fun `prepareUndo - Discards the account signed up once the session no longer names it`() = runTest {
        val session = session(signedUp = true)
        val withoutSecondFactor = mockk<OnGoingInteractiveFlowSession>()
        val signedOut = mockk<OnGoingInteractiveFlowSession>()
        coEvery { mfaManager.withdrawSecondFactor(session) } returns withoutSecondFactor
        coEvery { sessionManager.unsetAuthenticatedUserId(withoutSecondFactor) } returns signedOut
        coJustRun { provisionalAccountManager.discard(signedOut, userId) }

        val undo = undoer.prepareUndo(session) as PreparedUndo.Apply

        assertSame(signedOut, undo.apply(session))
        coVerifyOrder {
            sessionManager.unsetAuthenticatedUserId(withoutSecondFactor)
            provisionalAccountManager.discard(signedOut, userId)
        }
    }

    @Test
    fun `prepareUndo - Passes where the session holds no account`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> { every { userId } returns null }

        assertEquals(PreparedUndo.Pass, undoer.prepareUndo(session))
    }

    @Test
    fun `prepareUndo - Passes where a password reset's code gave the session its account`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { userId } returns this@AccountEstablishingStepUndoerTest.userId
            every { steps } returns listOf(
                InteractiveFlowStep.PASSWORD_RESET,
                InteractiveFlowStep.PASSWORD_RESET_VALIDATION,
                InteractiveFlowStep.PASSWORD_RESET_CHOICE,
                InteractiveFlowStep.SIGN_IN
            )
        }
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns
            InteractiveFlowSessionStepPasswordReset(
                sessionId = UUID.randomUUID(),
                login = "person@example.com",
                userId = userId,
                requestedDate = LocalDateTime.now(),
                codeProvenDate = LocalDateTime.now()
            )

        assertEquals(PreparedUndo.Pass, undoer.prepareUndo(session))
    }

    @Test
    fun `prepareUndo - Passes where a re-authentication's proof gave the session its account`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { userId } returns this@AccountEstablishingStepUndoerTest.userId
            every { steps } returns listOf(
                InteractiveFlowStep.REAUTHENTICATION,
                InteractiveFlowStep.LINK_PROVIDER,
                InteractiveFlowStep.SIGN_IN
            )
        }
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns
            mockk { every { primaryCredentialProven } returns true }

        assertEquals(PreparedUndo.Pass, undoer.prepareUndo(session))
    }
}
