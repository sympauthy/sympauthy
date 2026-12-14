package com.sympauthy.business.flow.step.mfaenrollment

import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.FailedInteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.PreparedUndo
import com.sympauthy.business.flow.mfa.InteractiveFlowSessionMfaManager
import com.sympauthy.business.mfa.MfaMethodType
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
class MfaEnrollmentInteractiveFlowStepHandlerTest {

    @MockK
    lateinit var enrollmentManager: MfaEnrollmentInteractiveFlowStepManager

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var mfaManager: InteractiveFlowSessionMfaManager

    @InjectMockKs
    lateinit var handler: MfaEnrollmentInteractiveFlowStepHandler

    private fun session(
        mfaPassed: Boolean = false,
        steps: List<InteractiveFlowStep> = listOf(InteractiveFlowStep.SIGN_UP, InteractiveFlowStep.MFA_ENROLLMENT)
    ) = mockk<OnGoingInteractiveFlowSession> {
        every { this@mockk.mfaPassed } returns mfaPassed
        every { this@mockk.steps } returns steps
    }

    private val enrolledSteps = listOf(
        InteractiveFlowStep.SIGN_UP,
        InteractiveFlowStep.MFA_ENROLLMENT,
        InteractiveFlowStep.PASSKEY_ENROLLMENT
    )

    @Test
    fun `prepareUndo - Offers the enrollment skipped again`() = runTest {
        val skipped = session(mfaPassed = true)
        val offeredAgain = mockk<OnGoingInteractiveFlowSession>()
        coEvery { enrollmentManager.fetchFirstChoicePassedOverDateOrNull(skipped) } returns null
        every { enrollmentManager.isNothingUsableOffered(skipped) } returns false
        coEvery { sessionManager.unsetMfaPassed(skipped) } returns offeredAgain

        val undo = handler.prepareUndo(skipped) as PreparedUndo.Apply

        assertSame(offeredAgain, undo.apply(skipped))
    }

    @Test
    fun `prepareUndo - Passes over a choice passed over, whatever the pages said of their browser since`() = runTest {
        val passedOver = session(mfaPassed = true)
        coEvery { enrollmentManager.fetchFirstChoicePassedOverDateOrNull(passedOver) } returns LocalDateTime.now()

        assertEquals(PreparedUndo.Pass, handler.prepareUndo(passedOver))
        coVerify(exactly = 0) { sessionManager.unsetMfaPassed(any()) }
    }

    @Test
    fun `prepareUndo - Passes over a choice skipped that now offers nothing the browser can use`() = runTest {
        val skipped = session(mfaPassed = true)
        coEvery { enrollmentManager.fetchFirstChoicePassedOverDateOrNull(skipped) } returns null
        every { enrollmentManager.isNothingUsableOffered(skipped) } returns true

        assertEquals(PreparedUndo.Pass, handler.prepareUndo(skipped))
        coVerify(exactly = 0) { sessionManager.unsetMfaPassed(any()) }
    }

    @Test
    fun `prepareUndo - Passes over an enrollment the method's step settled`() = runTest {
        assertEquals(PreparedUndo.Pass, handler.prepareUndo(session(mfaPassed = true, steps = enrolledSteps)))
    }

    @Test
    fun `prepareUndo - Passes over an enrollment neither skipped nor passed`() = runTest {
        val pending = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns false }

        assertEquals(PreparedUndo.Pass, handler.prepareUndo(pending))
    }

    @Test
    fun `prepareWithdrawal - Offers no back from the second choice, which a method enrolled stands behind`() = runTest {
        val session = session(mfaPassed = true, steps = enrolledSteps)
        coEvery { enrollmentManager.isOnSecondChoice(session) } returns true

        assertEquals(PreparedUndo.Stop, handler.prepareWithdrawal(session))
    }

    @Test
    fun `prepareWithdrawal - Withdraws nothing from the first choice`() = runTest {
        val session = session()
        coEvery { enrollmentManager.isOnSecondChoice(session) } returns false

        assertNull(handler.prepareWithdrawal(session))
    }

    @Test
    fun `nextPageOrNull - Presents the selection page where the end-user picks a method`() = runTest {
        val session = session()
        coEvery { enrollmentManager.isSelectionPresented(session) } returns true

        assertEquals(InteractiveFlowStepPage.MfaSelectionForEnrollment, handler.nextPageOrNull(session, mockk()))
    }

    @Test
    fun `nextPageOrNull - Presents no page where there is nothing to pick between`() = runTest {
        val session = session()
        coEvery { enrollmentManager.isSelectionPresented(session) } returns false

        assertNull(handler.nextPageOrNull(session, mockk()))
    }

    @Test
    fun `nextPageOrNull - Presents the selection page again for the second choice`() = runTest {
        val session = session(mfaPassed = true, steps = enrolledSteps)
        coEvery { enrollmentManager.isOnSecondChoice(session) } returns true

        assertEquals(InteractiveFlowStepPage.MfaSelectionForEnrollment, handler.nextPageOrNull(session, mockk()))
    }

    @Test
    fun `nextPageOrNull - Is settled once the method's step follows it and no second choice is left`() = runTest {
        val session = session(mfaPassed = true, steps = enrolledSteps)
        coEvery { enrollmentManager.isOnSecondChoice(session) } returns false

        assertNull(handler.nextPageOrNull(session, mockk()))
        coVerify(exactly = 0) { enrollmentManager.isSelectionPresented(any()) }
    }

    @Test
    fun `nextPageOrNull - Is settled once MFA is passed by a skip`() = runTest {
        val session = session(mfaPassed = true)

        assertNull(handler.nextPageOrNull(session, mockk()))
        coVerify(exactly = 0) { enrollmentManager.isSelectionPresented(any()) }
    }

    @Test
    fun `followUpSteps - Follows up with the one method to enroll while MFA is not passed`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns false }
        every { enrollmentManager.getEnrollableMethodTypes(session) } returns listOf(MfaMethodType.PASSKEY)

        assertEquals(listOf(InteractiveFlowStep.PASSKEY_ENROLLMENT), handler.followUpSteps(session))
    }

    @Test
    fun `followUpSteps - Follows up with nothing where several methods are offered`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns false }
        every { enrollmentManager.getEnrollableMethodTypes(session) } returns
            listOf(MfaMethodType.TOTP, MfaMethodType.PASSKEY)

        assertEquals(emptyList<InteractiveFlowStep>(), handler.followUpSteps(session))
    }

    @Test
    fun `followUpSteps - Follows up with nothing once MFA is passed`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns true }

        assertEquals(emptyList<InteractiveFlowStep>(), handler.followUpSteps(session))
    }

    @Test
    fun `debugInformation - Names the enrolled methods, when this session passed MFA and skipped the second choice`() =
        runTest {
            val userId = UUID.randomUUID()
            val mfaPassedDate = LocalDateTime.now()
            val skippedDate = mfaPassedDate.plusSeconds(5)
            val session = mockk<OnGoingInteractiveFlowSession> {
                every { this@mockk.userId } returns userId
                every { this@mockk.mfaPassedDate } returns mfaPassedDate
            }
            coEvery { mfaManager.findHeldMethodTypes(userId) } returns listOf(MfaMethodType.TOTP, MfaMethodType.PASSKEY)
            coEvery { enrollmentManager.fetchSecondChoiceSkippedDateOrNull(session) } returns skippedDate
            coEvery { enrollmentManager.fetchFirstChoicePassedOverDateOrNull(session) } returns null

            assertEquals(
                listOf(
                    DebugInformation.TextList("enrolled_methods", listOf("totp", "passkey")),
                    DebugInformation.Date("mfa_passed_at", mfaPassedDate),
                    DebugInformation.Date("second_choice_skipped_at", skippedDate),
                    DebugInformation.Date("first_choice_passed_over_at", null)
                ),
                handler.debugInformation(session)
            )
        }

    @Test
    fun `debugInformation - Says no method where the account has enrolled nothing, which the stall looks like`() =
        runTest {
            val userId = UUID.randomUUID()
            val session = mockk<OnGoingInteractiveFlowSession> {
                every { this@mockk.userId } returns userId
                every { mfaPassedDate } returns null
            }
            coEvery { mfaManager.findHeldMethodTypes(userId) } returns emptyList()
            coEvery { enrollmentManager.fetchSecondChoiceSkippedDateOrNull(session) } returns null
            coEvery { enrollmentManager.fetchFirstChoicePassedOverDateOrNull(session) } returns null

            val information = handler.debugInformation(session)

            assertEquals(emptyList<String>(), information.first { it.code == "enrolled_methods" }.value)
        }

    @Test
    fun `debugInformation - Answers for a session with no user`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { userId } returns null
            every { mfaPassedDate } returns null
        }
        coEvery { enrollmentManager.fetchSecondChoiceSkippedDateOrNull(session) } returns null
        coEvery { enrollmentManager.fetchFirstChoicePassedOverDateOrNull(session) } returns null

        val information = handler.debugInformation(session)

        assertEquals(CODES, information.map { it.code })
        assertTrue(information.all { it.value == null })
    }

    @Test
    fun `debugInformation - Answers for a session that reached a terminal status`() = runTest {
        val session = mockk<FailedInteractiveFlowSession>()
        coEvery { enrollmentManager.fetchSecondChoiceSkippedDateOrNull(session) } returns null
        coEvery { enrollmentManager.fetchFirstChoicePassedOverDateOrNull(session) } returns null

        val information = handler.debugInformation(session)

        assertEquals(CODES, information.map { it.code })
        assertTrue(information.all { it.value == null })
    }

    private companion object {
        val CODES = listOf(
            "enrolled_methods",
            "mfa_passed_at",
            "second_choice_skipped_at",
            "first_choice_passed_over_at"
        )
    }
}
