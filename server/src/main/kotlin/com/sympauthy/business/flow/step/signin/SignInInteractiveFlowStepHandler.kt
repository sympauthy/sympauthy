package com.sympauthy.business.flow.step.signin

import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepHandler
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowWalkContext
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.PreparedUndo
import com.sympauthy.business.flow.SIGN_IN_ANY_ACCOUNT
import com.sympauthy.business.flow.mfa.InteractiveFlowSessionMfaManager
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * [InteractiveFlowStepHandler] for [InteractiveFlowStep.SIGN_IN]: the end-user signs in to any account, and
 * the step is settled once the session holds one, however it came to hold it.
 *
 * A credential verified on the sign-in step is applied by [AccountEstablishingCredentialApplier]; this handler only
 * reads whether the session holds an account, and declares the second factor that account calls for as its
 * follow-up, so the end-user passes it before anything after the sign-in runs.
 */
@Singleton
class SignInInteractiveFlowStepHandler(
    @Inject private val mfaManager: InteractiveFlowSessionMfaManager,
    @Inject private val undoer: AccountEstablishingStepUndoer,
) : InteractiveFlowStepHandler {

    override val step = InteractiveFlowStep.SIGN_IN

    override suspend fun nextPageOrNull(
        session: OnGoingInteractiveFlowSession,
        walkContext: InteractiveFlowWalkContext
    ): InteractiveFlowStepPage? {
        return if (session.userId == null) SIGN_IN_ANY_ACCOUNT else null
    }

    override suspend fun followUpSteps(session: OnGoingInteractiveFlowSession): List<InteractiveFlowStep> {
        return mfaManager.getFollowUpSteps(session)
    }

    override suspend fun prepareUndo(session: OnGoingInteractiveFlowSession): PreparedUndo {
        return undoer.prepareUndo(session)
    }

    /**
     * Nothing: the account it settles is the session's own user, which the admin API publishes beside it.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> = emptyList()
}
