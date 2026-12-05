package com.sympauthy.business.flow.step.mfachallenge.manager

import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.CancelledInteractiveFlowSession
import com.sympauthy.business.flow.model.DebugInformation
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PreparedUndo
import com.sympauthy.business.mfa.manager.TotpManager
import com.sympauthy.business.mfa.model.MfaMethodType
import io.mockk.coEvery
import io.mockk.coVerify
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
class MfaChallengeInteractiveFlowStepHandlerTest {

    @MockK
    lateinit var challengeManager: MfaChallengeInteractiveFlowStepManager

    @MockK
    lateinit var totpManager: TotpManager

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @InjectMockKs
    lateinit var handler: MfaChallengeInteractiveFlowStepHandler

    private val userId = UUID.randomUUID()

    private fun session(
        userId: UUID? = this.userId,
        steps: List<InteractiveFlowStep> = listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.MFA_CHALLENGE)
    ) = mockk<OnGoingInteractiveFlowSession> {
        every { mfaPassed } returns false
        every { this@mockk.steps } returns steps
        every { this@mockk.userId } returns userId
    }

    @Test
    fun `prepareUndo - Takes the method picked out where there was a choice and it is not passed`() = runTest {
        val answered = session(
            steps = listOf(
                InteractiveFlowStep.SIGN_IN,
                InteractiveFlowStep.MFA_CHALLENGE,
                InteractiveFlowStep.TOTP_CHALLENGE
            )
        )
        val backToSelection = mockk<OnGoingInteractiveFlowSession>()
        coEvery { challengeManager.isChoiceOffered(userId) } returns true
        coEvery {
            sessionManager.removeSteps(answered, listOf(InteractiveFlowStep.TOTP_CHALLENGE))
        } returns backToSelection

        val undo = handler.prepareUndo(answered) as PreparedUndo.Apply

        assertSame(backToSelection, undo.apply(answered))
    }

    @Test
    fun `prepareUndo - Passes over a selection page never shown`() = runTest {
        val answered = session(
            steps = listOf(
                InteractiveFlowStep.SIGN_IN,
                InteractiveFlowStep.MFA_CHALLENGE,
                InteractiveFlowStep.TOTP_CHALLENGE
            )
        )
        coEvery { challengeManager.isChoiceOffered(userId) } returns false

        assertEquals(PreparedUndo.Pass, handler.prepareUndo(answered))
    }

    @Test
    fun `prepareUndo - Passes while no method was picked`() = runTest {
        assertEquals(PreparedUndo.Pass, handler.prepareUndo(session()))
        coVerify(exactly = 0) { challengeManager.isChoiceOffered(any()) }
    }

    @Test
    fun `nextPageOrNull - Presents the selection page where the account enrolled several methods`() = runTest {
        coEvery { challengeManager.isChoiceOffered(userId) } returns true

        assertEquals(InteractiveFlowStepPage.MfaSelectionForChallenge, handler.nextPageOrNull(session()))
    }

    @Test
    fun `nextPageOrNull - Presents no page where the account enrolled a single method`() = runTest {
        coEvery { challengeManager.isChoiceOffered(userId) } returns false

        assertNull(handler.nextPageOrNull(session()))
    }

    @Test
    fun `nextPageOrNull - Presents the selection page to a session holding no account`() = runTest {
        assertEquals(
            InteractiveFlowStepPage.MfaSelectionForChallenge,
            handler.nextPageOrNull(session(userId = null))
        )
        coVerify(exactly = 0) { challengeManager.isChoiceOffered(any()) }
    }

    @Test
    fun `nextPageOrNull - Is settled once the method's step follows it`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { mfaPassed } returns false
            every { steps } returns listOf(
                InteractiveFlowStep.SIGN_IN,
                InteractiveFlowStep.MFA_CHALLENGE,
                InteractiveFlowStep.TOTP_CHALLENGE
            )
        }

        assertNull(handler.nextPageOrNull(session))
        coVerify(exactly = 0) { challengeManager.isChoiceOffered(any()) }
    }

    @Test
    fun `nextPageOrNull - Is settled once MFA is passed`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns true }

        assertNull(handler.nextPageOrNull(session))
        coVerify(exactly = 0) { challengeManager.isChoiceOffered(any()) }
    }

    @Test
    fun `followUpSteps - Follows up with the TOTP challenge while MFA is not passed`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns false }

        assertEquals(listOf(InteractiveFlowStep.TOTP_CHALLENGE), handler.followUpSteps(session))
    }

    @Test
    fun `followUpSteps - Follows up with nothing once MFA is passed`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns true }

        assertEquals(emptyList<InteractiveFlowStep>(), handler.followUpSteps(session))
    }

    @Test
    fun `debugInformation - Names when MFA was passed and what there is to challenge with`() = runTest {
        val mfaPassedDate = LocalDateTime.now()
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { this@mockk.userId } returns this@MfaChallengeInteractiveFlowStepHandlerTest.userId
            every { this@mockk.mfaPassedDate } returns mfaPassedDate
        }
        coEvery { totpManager.findEnrolledMethodTypes(userId) } returns listOf(MfaMethodType.TOTP)

        assertEquals(
            listOf(
                DebugInformation.Date("mfa_passed_at", mfaPassedDate),
                DebugInformation.TextList("challengeable_methods", listOf("totp"))
            ),
            handler.debugInformation(session)
        )
    }

    @Test
    fun `debugInformation - Says no method where the account has enrolled nothing, which the stall looks like`() =
        runTest {
            val session = mockk<OnGoingInteractiveFlowSession> {
                every { this@mockk.userId } returns this@MfaChallengeInteractiveFlowStepHandlerTest.userId
                every { mfaPassedDate } returns null
            }
            coEvery { totpManager.findEnrolledMethodTypes(userId) } returns emptyList()

            val information = handler.debugInformation(session)

            assertEquals(emptyList<String>(), information.first { it.code == "challengeable_methods" }.value)
        }

    @Test
    fun `debugInformation - Answers for a session with no user`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { userId } returns null
            every { mfaPassedDate } returns null
        }

        val information = handler.debugInformation(session)

        assertEquals(listOf("mfa_passed_at", "challengeable_methods"), information.map { it.code })
        assertTrue(information.all { it.value == null })
    }

    @Test
    fun `debugInformation - Answers for a session that reached a terminal status`() = runTest {
        val cancelled = mockk<CancelledInteractiveFlowSession> { every { userId } returns null }

        val information = handler.debugInformation(cancelled)

        assertEquals(listOf("mfa_passed_at", "challengeable_methods"), information.map { it.code })
        assertTrue(information.all { it.value == null })
    }
}
