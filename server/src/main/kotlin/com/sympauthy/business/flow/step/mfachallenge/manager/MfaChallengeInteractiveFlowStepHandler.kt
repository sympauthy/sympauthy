package com.sympauthy.business.flow.step.mfachallenge.manager

import com.sympauthy.business.flow.manager.InteractiveFlowStepHandler
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.DebugInformation
import com.sympauthy.business.flow.model.mfaPassedDateOrNull
import com.sympauthy.business.flow.model.userIdOrNull
import com.sympauthy.business.mfa.manager.TotpManager
import com.sympauthy.platform.util.wireName
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * [InteractiveFlowStepHandler] for [InteractiveFlowStep.MFA_CHALLENGE].
 *
 * Drives the end-user through a challenge with an already-enrolled MFA method. The step resolves once the
 * end-user has passed the MFA step for the session — set when a valid TOTP code is submitted.
 *
 * While not resolved, it presents the challenge method-selection step
 * ([InteractiveFlowStepPage.MfaSelectionForChallenge]); that page lets the end-user choose which enrolled method
 * to challenge, auto-redirecting to the method's challenge step when a single method is enrolled.
 *
 * This step is only ever a follow-up of another step that established an enrolled account. It has no terminal
 * effect: passing MFA is recorded during its step, so the engine simply marks it complete once resolved.
 */
@Singleton
class MfaChallengeInteractiveFlowStepHandler(
    @Inject private val totpManager: TotpManager,
) : InteractiveFlowStepHandler {

    override val step = InteractiveFlowStep.MFA_CHALLENGE

    override suspend fun nextPageOrNull(session: OnGoingInteractiveFlowSession): InteractiveFlowStepPage? {
        return if (session.mfaPassed) null else InteractiveFlowStepPage.MfaSelectionForChallenge
    }

    /**
     * Whether the challenge has been passed, and which methods there are to pass it with — a challenge with
     * nothing to offer being the way this step stalls.
     *
     * Only the **types** of the account's methods are read, so no TOTP seed and no recovery code ever reaches
     * here: one published here is a second factor defeated for good.
     *
     * A session with no user has no methods to read, and answers with nothing. An account that has enrolled
     * none answers an empty list instead — which is how this step stalls, and it must not read as a value
     * nobody could look up.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> {
        val challengeable = session.userIdOrNull?.let { userId ->
            totpManager.findEnrolledMethodTypes(userId).map { it.wireName }
        }
        return listOf(
            DebugInformation.Date("mfa_passed_at", session.mfaPassedDateOrNull),
            DebugInformation.TextList("challengeable_methods", challengeable)
        )
    }
}
