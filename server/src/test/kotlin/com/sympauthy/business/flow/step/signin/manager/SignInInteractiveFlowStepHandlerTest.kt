package com.sympauthy.business.flow.step.signin.manager

import com.sympauthy.business.flow.mfa.manager.InteractiveFlowSessionMfaManager
import com.sympauthy.business.flow.model.FailedInteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowType
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PreparedUndo
import com.sympauthy.business.flow.model.SIGN_IN_ANY_ACCOUNT
import io.mockk.coEvery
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
class SignInInteractiveFlowStepHandlerTest {

    @MockK
    lateinit var mfaManager: InteractiveFlowSessionMfaManager

    @MockK
    lateinit var undoer: AccountEstablishingStepUndoer

    @InjectMockKs
    lateinit var handler: SignInInteractiveFlowStepHandler

    @Test
    fun `prepareUndo - Undoes the account the step established`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val undo = PreparedUndo.Apply { it }
        coEvery { undoer.prepareUndo(session) } returns undo

        assertSame(undo, handler.prepareUndo(session))
    }

    @Test
    fun `nextPageOrNull - Returns the sign-in page while the session holds no account`() = runTest {
        assertEquals(SIGN_IN_ANY_ACCOUNT, handler.nextPageOrNull(sessionOf(userId = null)))
    }

    @Test
    fun `nextPageOrNull - Returns null once the session holds an account`() = runTest {
        assertNull(handler.nextPageOrNull(sessionOf(userId = UUID.randomUUID())))
    }

    @Test
    fun `followUpSteps - Returns the second factor the account calls for`() = runTest {
        val session = sessionOf(userId = UUID.randomUUID())
        coEvery { mfaManager.getFollowUpSteps(session) } returns listOf(InteractiveFlowStep.MFA_CHALLENGE)

        assertEquals(listOf(InteractiveFlowStep.MFA_CHALLENGE), handler.followUpSteps(session))
    }

    @Test
    fun `debugInformation - Emits nothing for a session holding no account`() = runTest {
        assertTrue(handler.debugInformation(sessionOf(userId = null)).isEmpty())
    }

    @Test
    fun `debugInformation - Emits nothing for a session holding an account`() = runTest {
        assertTrue(handler.debugInformation(sessionOf(userId = UUID.randomUUID())).isEmpty())
    }

    @Test
    fun `debugInformation - Emits nothing for a session no longer running`() = runTest {
        // Nothing is stubbed on the session: reaching the assertion proves none of it was read.
        assertTrue(handler.debugInformation(mockk<FailedInteractiveFlowSession>()).isEmpty())
    }

    private fun sessionOf(userId: UUID?) = OnGoingInteractiveFlowSession(
        id = UUID.randomUUID(),
        steps = listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.CLAIMS, InteractiveFlowStep.CLAIMS_VALIDATION),
        flowType = InteractiveFlowType.OAUTH2_AUTHORIZE,
        initiatingClientId = "client-id",
        uiLocales = emptyList(),
        flowId = "flow-id",
        expirationDate = LocalDateTime.now().plusHours(1),
        startedBy = null,
        handBack = null,
        sessionDate = LocalDateTime.now(),
        userId = userId
    )
}
