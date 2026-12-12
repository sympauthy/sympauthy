package com.sympauthy.business.flow.step.passkeyenrollment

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
 * [InteractiveFlowStepHandler] for [InteractiveFlowStep.PASSKEY_ENROLLMENT]: the end-user registers a passkey, on the
 * passkey enrollment page ([InteractiveFlowStepPage.MfaPasskeyEnroll]).
 *
 * The step is settled once the session's second factor is passed, which registering a passkey does, through
 * [PasskeyEnrollmentInteractiveFlowStepManager]. It has no terminal effect.
 */
@Singleton
class PasskeyEnrollmentInteractiveFlowStepHandler : InteractiveFlowStepHandler {

    override val step = InteractiveFlowStep.PASSKEY_ENROLLMENT

    override val pageServedBeside = setOf(InteractiveFlowStep.MFA_ENROLLMENT)

    override suspend fun nextPageOrNull(
        session: OnGoingInteractiveFlowSession,
        walkContext: InteractiveFlowWalkContext
    ): InteractiveFlowStepPage? {
        return if (session.mfaPassed) null else InteractiveFlowStepPage.MfaPasskeyEnroll
    }

    /**
     * [PreparedUndo.Stop] once a passkey is registered: it is the account's from then on, and the person's device
     * holds it.
     */
    override suspend fun prepareUndo(session: OnGoingInteractiveFlowSession): PreparedUndo {
        return if (session.mfaPassed) PreparedUndo.Stop else PreparedUndo.Pass
    }

    /**
     * When the session passed its second factor. Nothing of the passkey itself is read, so its key never reaches here.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> {
        return listOf(DebugInformation.Date("mfa_passed_at", session.mfaPassedDateOrNull))
    }
}
