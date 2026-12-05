package com.sympauthy.business.flow.step.mfaenrollment.manager

import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.DebugInformation
import com.sympauthy.business.flow.model.FailedInteractiveFlowSession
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
class MfaEnrollmentInteractiveFlowStepHandlerTest {

    @MockK
    lateinit var enrollmentManager: MfaEnrollmentInteractiveFlowStepManager

    @MockK
    lateinit var totpManager: TotpManager

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @InjectMockKs
    lateinit var handler: MfaEnrollmentInteractiveFlowStepHandler

    private fun session(
        mfaPassed: Boolean = false,
        steps: List<InteractiveFlowStep> = listOf(InteractiveFlowStep.SIGN_UP, InteractiveFlowStep.MFA_ENROLLMENT)
    ) = mockk<OnGoingInteractiveFlowSession> {
        every { this@mockk.mfaPassed } returns mfaPassed
        if (!mfaPassed) every { this@mockk.steps } returns steps
    }

    @Test
    fun `prepareUndo - Offers the enrollment skipped again`() = runTest {
        val skipped = mockk<OnGoingInteractiveFlowSession> {
            every { mfaPassed } returns true
            every { steps } returns listOf(InteractiveFlowStep.SIGN_UP, InteractiveFlowStep.MFA_ENROLLMENT)
        }
        val offeredAgain = mockk<OnGoingInteractiveFlowSession>()
        coEvery { sessionManager.unsetMfaPassed(skipped) } returns offeredAgain

        val undo = handler.prepareUndo(skipped) as PreparedUndo.Apply

        assertSame(offeredAgain, undo.apply(skipped))
    }

    @Test
    fun `prepareUndo - Passes over an enrollment the method's step settled`() = runTest {
        val enrolled = mockk<OnGoingInteractiveFlowSession> {
            every { mfaPassed } returns true
            every { steps } returns listOf(
                InteractiveFlowStep.SIGN_UP,
                InteractiveFlowStep.MFA_ENROLLMENT,
                InteractiveFlowStep.TOTP_ENROLLMENT
            )
        }

        assertEquals(PreparedUndo.Pass, handler.prepareUndo(enrolled))
    }

    @Test
    fun `prepareUndo - Passes over an enrollment neither skipped nor passed`() = runTest {
        val pending = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns false }

        assertEquals(PreparedUndo.Pass, handler.prepareUndo(pending))
    }

    @Test
    fun `nextPageOrNull - Presents the selection page where the enrollment may be skipped`() = runTest {
        val session = session()
        coEvery { enrollmentManager.isEnrollmentSkippable(session) } returns true

        assertEquals(InteractiveFlowStepPage.MfaSelectionForEnrollment, handler.nextPageOrNull(session))
    }

    @Test
    fun `nextPageOrNull - Presents no page where there is nothing to pick between`() = runTest {
        val session = session()
        coEvery { enrollmentManager.isEnrollmentSkippable(session) } returns false

        assertNull(handler.nextPageOrNull(session))
    }

    @Test
    fun `nextPageOrNull - Is settled once the method's step follows it`() = runTest {
        val session = session(
            steps = listOf(
                InteractiveFlowStep.SIGN_UP,
                InteractiveFlowStep.MFA_ENROLLMENT,
                InteractiveFlowStep.TOTP_ENROLLMENT
            )
        )

        assertNull(handler.nextPageOrNull(session))
        coVerify(exactly = 0) { enrollmentManager.isEnrollmentSkippable(any()) }
    }

    @Test
    fun `nextPageOrNull - Is settled once MFA is passed`() = runTest {
        val session = session(mfaPassed = true)

        assertNull(handler.nextPageOrNull(session))
        coVerify(exactly = 0) { enrollmentManager.isEnrollmentSkippable(any()) }
    }

    @Test
    fun `followUpSteps - Follows up with the TOTP enrollment while MFA is not passed`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns false }

        assertEquals(listOf(InteractiveFlowStep.TOTP_ENROLLMENT), handler.followUpSteps(session))
    }

    @Test
    fun `followUpSteps - Follows up with nothing once MFA is passed`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns true }

        assertEquals(emptyList<InteractiveFlowStep>(), handler.followUpSteps(session))
    }

    @Test
    fun `debugInformation - Names the enrolled method and when this session passed MFA`() = runTest {
        val userId = UUID.randomUUID()
        val mfaPassedDate = LocalDateTime.now()
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { this@mockk.userId } returns userId
            every { this@mockk.mfaPassedDate } returns mfaPassedDate
        }
        coEvery { totpManager.findEnrolledMethodTypes(userId) } returns listOf(MfaMethodType.TOTP)

        assertEquals(
            listOf(
                DebugInformation.TextList("enrolled_methods", listOf("totp")),
                DebugInformation.Date("mfa_passed_at", mfaPassedDate)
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
            coEvery { totpManager.findEnrolledMethodTypes(userId) } returns emptyList()

            val information = handler.debugInformation(session)

            assertEquals(emptyList<String>(), information.first { it.code == "enrolled_methods" }.value)
        }

    @Test
    fun `debugInformation - Answers for a session with no user`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { userId } returns null
            every { mfaPassedDate } returns null
        }

        val information = handler.debugInformation(session)

        assertEquals(listOf("enrolled_methods", "mfa_passed_at"), information.map { it.code })
        assertTrue(information.all { it.value == null })
    }

    @Test
    fun `debugInformation - Answers for a session that reached a terminal status`() = runTest {
        val information = handler.debugInformation(mockk<FailedInteractiveFlowSession>())

        assertEquals(listOf("enrolled_methods", "mfa_passed_at"), information.map { it.code })
        assertTrue(information.all { it.value == null })
    }
}
