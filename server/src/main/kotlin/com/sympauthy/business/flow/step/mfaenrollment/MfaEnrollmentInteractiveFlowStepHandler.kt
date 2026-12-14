package com.sympauthy.business.flow.step.mfaenrollment

import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepHandler
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowWalkContext
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.PreparedUndo
import com.sympauthy.business.flow.mfa.ENROLLMENT_STEPS
import com.sympauthy.business.flow.mfa.InteractiveFlowSessionMfaManager
import com.sympauthy.business.flow.mfa.enrollmentStep
import com.sympauthy.business.flow.mfaPassedDateOrNull
import com.sympauthy.business.flow.userIdOrNull
import com.sympauthy.platform.wireName
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * [InteractiveFlowStepHandler] for [InteractiveFlowStep.MFA_ENROLLMENT]: the end-user picks the MFA method to enroll,
 * or skips the enrollment where it is optional, on the enrollment selection page
 * ([InteractiveFlowStepPage.MfaSelectionForEnrollment]).
 *
 * Where the browser can use none of the methods offered, the selection page still presents itself, and passes the
 * enrollment over or fails the session as [MfaEnrollmentInteractiveFlowStepManager.routeEnrollment] says.
 *
 * The step is settled once a method's step follows it — the method's page records it when the end-user enrolls a
 * method there — or once the session's second factor is passed, which skipping the enrollment does. Where there is
 * nothing to pick between, it presents no page, and its follow-up is the one method's step. Once a method is
 * enrolled, it presents the page again for the second choice, as [MfaEnrollmentInteractiveFlowStepManager] describes,
 * until the end-user enrolls another method or skips it.
 *
 * The step has no terminal effect: passing MFA is recorded on the method's page, so the engine simply marks it
 * complete once resolved.
 */
@Singleton
class MfaEnrollmentInteractiveFlowStepHandler(
    @Inject private val enrollmentManager: MfaEnrollmentInteractiveFlowStepManager,
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val mfaManager: InteractiveFlowSessionMfaManager,
) : InteractiveFlowStepHandler {

    override val step = InteractiveFlowStep.MFA_ENROLLMENT

    override suspend fun nextPageOrNull(
        session: OnGoingInteractiveFlowSession,
        walkContext: InteractiveFlowWalkContext
    ): InteractiveFlowStepPage? {
        val enrolling = session.steps.any { it in ENROLLMENT_STEPS }
        val presented = when {
            enrolling -> enrollmentManager.isOnSecondChoice(session)
            session.mfaPassed -> false
            else -> enrollmentManager.isSelectionPresented(session)
        }
        return if (presented) InteractiveFlowStepPage.MfaSelectionForEnrollment else null
    }

    /**
     * The one method's step, where there is one method to enroll, unless the session's second factor is passed.
     */
    override suspend fun followUpSteps(session: OnGoingInteractiveFlowSession): List<InteractiveFlowStep> {
        if (session.mfaPassed) return emptyList()
        return listOfNotNull(enrollmentManager.getEnrollableMethodTypes(session).singleOrNull()?.enrollmentStep)
    }

    /**
     * The enrollment the end-user skipped is offered again. [PreparedUndo.Pass] where none was skipped: a method's step
     * settled it, and is the one to answer. So where the choice was passed over, whatever the pages said of their
     * browser since: the end-user did nothing on it. And so where it now offers nothing the browser can use: undone, it
     * would only be passed over again.
     */
    override suspend fun prepareUndo(session: OnGoingInteractiveFlowSession): PreparedUndo {
        if (!session.mfaPassed || session.steps.any { it in ENROLLMENT_STEPS }) return PreparedUndo.Pass
        if (enrollmentManager.fetchFirstChoicePassedOverDateOrNull(session) != null) return PreparedUndo.Pass
        if (enrollmentManager.isNothingUsableOffered(session)) return PreparedUndo.Pass
        return PreparedUndo.Apply(sessionManager::unsetMfaPassed)
    }

    /**
     * [PreparedUndo.Stop] on the second choice: the end-user stands on it having enrolled a method, which is the
     * account's from then on, so no back crosses it.
     */
    override suspend fun prepareWithdrawal(session: OnGoingInteractiveFlowSession): PreparedUndo? {
        return if (enrollmentManager.isOnSecondChoice(session)) PreparedUndo.Stop else null
    }

    /**
     * Which methods the account has ended up with, when this session resolved the enrollment — which is the pair that
     * says whether it enrolled one here or arrived with it — when the end-user skipped the second choice, and when the
     * first was passed over, the browser able to use none of the methods it offered.
     *
     * Only the **types** of the account's methods are read, so the seed behind a TOTP enrollment, the key of a
     * passkey and the recovery codes beside them never reach here: one published here is a second factor defeated for
     * good, and undoing it means re-enrolling the person.
     *
     * A session with no user has no enrollments to read, and answers with nothing. An account that has
     * enrolled none answers an empty list instead: those are different facts, and this step stalls on the
     * second of them.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> {
        val enrolled = session.userIdOrNull?.let { userId ->
            mfaManager.findHeldMethodTypes(userId).map { it.wireName }
        }
        return listOf(
            DebugInformation.TextList("enrolled_methods", enrolled),
            DebugInformation.Date("mfa_passed_at", session.mfaPassedDateOrNull),
            DebugInformation.Date(
                "second_choice_skipped_at",
                enrollmentManager.fetchSecondChoiceSkippedDateOrNull(session)
            ),
            DebugInformation.Date(
                "first_choice_passed_over_at",
                enrollmentManager.fetchFirstChoicePassedOverDateOrNull(session)
            )
        )
    }
}
