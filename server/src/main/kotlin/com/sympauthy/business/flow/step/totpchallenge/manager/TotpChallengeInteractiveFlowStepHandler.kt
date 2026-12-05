package com.sympauthy.business.flow.step.totpchallenge.manager

import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.manager.InteractiveFlowStepHandler
import com.sympauthy.business.flow.model.DebugInformation
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PreparedUndo
import com.sympauthy.business.flow.model.mfaPassedDateOrNull
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * [InteractiveFlowStepHandler] for [InteractiveFlowStep.TOTP_CHALLENGE]: the end-user answers a TOTP challenge, on the
 * TOTP challenge page ([InteractiveFlowStepPage.MfaTotpChallenge]).
 *
 * The step is settled once the session's second factor is passed, which a code accepted by
 * [TotpChallengeInteractiveFlowStepManager] does. It has no terminal effect.
 */
@Singleton
class TotpChallengeInteractiveFlowStepHandler(
    @Inject private val sessionManager: InteractiveFlowSessionManager,
) : InteractiveFlowStepHandler {

    override val step = InteractiveFlowStep.TOTP_CHALLENGE

    override val pageServedBeside = setOf(InteractiveFlowStep.MFA_CHALLENGE)

    override suspend fun nextPageOrNull(session: OnGoingInteractiveFlowSession): InteractiveFlowStepPage? {
        return if (session.mfaPassed) null else InteractiveFlowStepPage.MfaTotpChallenge
    }

    /**
     * The second factor the session passed is unset, so the challenge is asked again: passing it proved the account
     * to this session, and changed nothing of the account.
     */
    override suspend fun prepareUndo(session: OnGoingInteractiveFlowSession): PreparedUndo {
        if (!session.mfaPassed) return PreparedUndo.Pass
        return PreparedUndo.Apply(sessionManager::unsetMfaPassed)
    }

    /**
     * When the session passed its second factor. Nothing of the account's methods is read, so no seed and no
     * recovery code ever reaches here.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> {
        return listOf(DebugInformation.Date("mfa_passed_at", session.mfaPassedDateOrNull))
    }
}
