package com.sympauthy.business.flow.step.totpenrollment.manager

import com.sympauthy.business.flow.manager.InteractiveFlowStepHandler
import com.sympauthy.business.flow.model.DebugInformation
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.mfaPassedDateOrNull
import jakarta.inject.Singleton

/**
 * [InteractiveFlowStepHandler] for [InteractiveFlowStep.TOTP_ENROLLMENT]: the end-user enrolls a TOTP authenticator,
 * on the TOTP enrollment page ([InteractiveFlowStepPage.MfaTotpEnroll]).
 *
 * The step is settled once the session's second factor is passed, which confirming the enrollment does, through
 * [InteractiveFlowSessionTotpEnrollmentManager]. It has no terminal effect.
 */
@Singleton
class TotpEnrollmentInteractiveFlowStepHandler : InteractiveFlowStepHandler {

    override val step = InteractiveFlowStep.TOTP_ENROLLMENT

    override suspend fun nextPageOrNull(session: OnGoingInteractiveFlowSession): InteractiveFlowStepPage? {
        return if (session.mfaPassed) null else InteractiveFlowStepPage.MfaTotpEnroll
    }

    /**
     * When the session passed its second factor. Nothing of the enrollment itself is read, so its seed and the
     * recovery codes beside it never reach here.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> {
        return listOf(DebugInformation.Date("mfa_passed_at", session.mfaPassedDateOrNull))
    }
}
