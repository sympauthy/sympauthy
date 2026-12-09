package com.sympauthy.business.flow.step.totpenrollment

import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepHandler
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowWalkContext
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.PreparedUndo
import com.sympauthy.business.flow.mfaPassedDateOrNull
import jakarta.inject.Singleton

/**
 * [InteractiveFlowStepHandler] for [InteractiveFlowStep.TOTP_ENROLLMENT]: the end-user enrolls a TOTP authenticator,
 * on the TOTP enrollment page ([InteractiveFlowStepPage.MfaTotpEnroll]).
 *
 * The step is settled once the session's second factor is passed, which confirming the enrollment does, through
 * [TotpEnrollmentInteractiveFlowStepManager]. It has no terminal effect.
 */
@Singleton
class TotpEnrollmentInteractiveFlowStepHandler : InteractiveFlowStepHandler {

    override val step = InteractiveFlowStep.TOTP_ENROLLMENT

    override val pageServedBeside = setOf(InteractiveFlowStep.MFA_ENROLLMENT)

    override suspend fun nextPageOrNull(
        session: OnGoingInteractiveFlowSession,
        walkContext: InteractiveFlowWalkContext
    ): InteractiveFlowStepPage? {
        return if (session.mfaPassed) null else InteractiveFlowStepPage.MfaTotpEnroll
    }

    /**
     * [PreparedUndo.Stop] once the enrollment is confirmed: the authenticator is the account's from then on, and the
     * person's authenticator holds its key.
     */
    override suspend fun prepareUndo(session: OnGoingInteractiveFlowSession): PreparedUndo {
        return if (session.mfaPassed) PreparedUndo.Stop else PreparedUndo.Pass
    }

    /**
     * When the session passed its second factor. Nothing of the enrollment itself is read, so its seed and the
     * recovery codes beside it never reach here.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> {
        return listOf(DebugInformation.Date("mfa_passed_at", session.mfaPassedDateOrNull))
    }
}
