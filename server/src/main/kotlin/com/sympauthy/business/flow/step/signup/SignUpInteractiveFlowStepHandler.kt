package com.sympauthy.business.flow.step.signup

import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepHandler
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowWalkContext
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.PreparedUndo
import com.sympauthy.business.flow.mfa.InteractiveFlowSessionMfaManager
import com.sympauthy.business.flow.step.signin.AccountEstablishingCredentialApplier
import com.sympauthy.business.flow.step.signin.AccountEstablishingStepUndoer
import com.sympauthy.business.flow.step.signin.SignInInteractiveFlowStepHandler
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * [InteractiveFlowStepHandler] for [InteractiveFlowStep.SIGN_UP]: the end-user signs up, and the step is
 * settled once the session holds an account, however it came to hold it — an end-user signing in to an existing
 * account where the sign-in step serves the sign-up settles it too.
 *
 * What tells it from [SignInInteractiveFlowStepHandler] is the page it presents; the account a credential
 * establishes is applied by [AccountEstablishingCredentialApplier] alike, and the second factor that account calls
 * for is its follow-up alike.
 */
@Singleton
class SignUpInteractiveFlowStepHandler(
    @Inject private val mfaManager: InteractiveFlowSessionMfaManager,
    @Inject private val undoer: AccountEstablishingStepUndoer,
) : InteractiveFlowStepHandler {

    override val step = InteractiveFlowStep.SIGN_UP

    override suspend fun nextPageOrNull(
        session: OnGoingInteractiveFlowSession,
        walkContext: InteractiveFlowWalkContext
    ): InteractiveFlowStepPage? {
        return if (session.userId == null) InteractiveFlowStepPage.SignUp else null
    }

    override suspend fun followUpSteps(session: OnGoingInteractiveFlowSession): List<InteractiveFlowStep> {
        return mfaManager.getFollowUpSteps(session)
    }

    override suspend fun prepareUndo(session: OnGoingInteractiveFlowSession): PreparedUndo {
        return undoer.prepareUndo(session)
    }

    /**
     * Nothing: the account it settles is the session's own user, which the admin API publishes beside it, and
     * whether it was signed up is the session's own `signed_up`.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> = emptyList()
}
