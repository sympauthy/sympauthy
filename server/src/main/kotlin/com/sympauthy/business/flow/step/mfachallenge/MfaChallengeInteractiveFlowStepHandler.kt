package com.sympauthy.business.flow.step.mfachallenge

import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepHandler
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowWalkContext
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.PreparedUndo
import com.sympauthy.business.flow.mfa.CHALLENGE_STEPS
import com.sympauthy.business.flow.mfa.challengeStep
import com.sympauthy.business.flow.mfaPassedDateOrNull
import com.sympauthy.business.flow.userIdOrNull
import com.sympauthy.platform.wireName
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * [InteractiveFlowStepHandler] for [InteractiveFlowStep.MFA_CHALLENGE]: the end-user picks which enrolled MFA method to
 * answer, on the challenge selection page ([InteractiveFlowStepPage.MfaSelectionForChallenge]).
 *
 * The step is settled once a method's step follows it — the method's page records it when the end-user answers a
 * challenge there. Where there is nothing to pick between, a single method being enrolled, it presents no page, and
 * its follow-up is the one method's step.
 *
 * This step is only ever a follow-up of another step that established an enrolled account. It has no terminal
 * effect: passing MFA is recorded on the method's page, so the engine simply marks it complete once resolved.
 */
@Singleton
class MfaChallengeInteractiveFlowStepHandler(
    @Inject private val challengeManager: MfaChallengeInteractiveFlowStepManager,
    @Inject private val sessionManager: InteractiveFlowSessionManager,
) : InteractiveFlowStepHandler {

    override val step = InteractiveFlowStep.MFA_CHALLENGE

    /**
     * The selection page while the session holding an account with several methods to answer with has not answered
     * one. A session holding no account is shown it too rather than let through: nothing passes a challenge for
     * nobody. So is one whose account holds no method its browser can use, whose selection page fails it.
     */
    override suspend fun nextPageOrNull(
        session: OnGoingInteractiveFlowSession,
        walkContext: InteractiveFlowWalkContext
    ): InteractiveFlowStepPage? {
        if (session.mfaPassed || session.steps.any { it in CHALLENGE_STEPS }) return null
        val userId = session.userId ?: return InteractiveFlowStepPage.MfaSelectionForChallenge
        if (!challengeManager.isChoiceOffered(session, userId)) return null
        return InteractiveFlowStepPage.MfaSelectionForChallenge
    }

    /**
     * The one method's step, where the account holds one method to answer with, unless the session's second factor is
     * passed.
     */
    override suspend fun followUpSteps(session: OnGoingInteractiveFlowSession): List<InteractiveFlowStep> {
        if (session.mfaPassed) return emptyList()
        val userId = session.userId ?: return emptyList()
        val methods = challengeManager.getChallengeableMethodTypes(session, userId)
        return listOfNotNull(methods.singleOrNull()?.challengeStep)
    }

    /**
     * Back to the selection page, where the end-user picked a method there and has not passed it: the method's step
     * the answer put after it is taken out. [PreparedUndo.Pass] where there was nothing to pick between, the
     * selection page never shown, and where the method's step is passed, which that step undoes.
     */
    override suspend fun prepareUndo(session: OnGoingInteractiveFlowSession): PreparedUndo {
        val userId = session.userId ?: return PreparedUndo.Pass
        if (session.mfaPassed || session.steps.none { it in CHALLENGE_STEPS }) return PreparedUndo.Pass
        if (!challengeManager.isChoiceOffered(session, userId)) return PreparedUndo.Pass
        return PreparedUndo.Apply { sessionManager.removeSteps(it, CHALLENGE_STEPS) }
    }

    /**
     * Whether the challenge has been passed, and which methods there are to pass it with — a challenge with
     * nothing to offer being the way this step stalls.
     *
     * Only the **types** of the account's methods are read, so no TOTP seed, no passkey's key and no recovery code
     * ever reaches here: one published here is a second factor defeated for good.
     *
     * A session with no user has no methods to read, and answers with nothing. An account that has enrolled
     * none answers an empty list instead — which is how this step stalls, and it must not read as a value
     * nobody could look up.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> {
        val challengeable = session.userIdOrNull?.let { userId ->
            challengeManager.getChallengeableMethodTypes(session, userId).map { it.wireName }
        }
        return listOf(
            DebugInformation.Date("mfa_passed_at", session.mfaPassedDateOrNull),
            DebugInformation.TextList("challengeable_methods", challengeable)
        )
    }
}
