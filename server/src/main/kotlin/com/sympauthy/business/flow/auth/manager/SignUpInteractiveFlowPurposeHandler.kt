package com.sympauthy.business.flow.auth.manager

import com.sympauthy.business.flow.manager.InteractiveFlowPurposeHandler
import com.sympauthy.business.flow.mfa.manager.InteractiveFlowSessionMfaManager
import com.sympauthy.business.flow.model.DebugInformation
import com.sympauthy.business.flow.model.InteractiveFlowPurpose
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * [InteractiveFlowPurposeHandler] for [InteractiveFlowPurpose.SIGN_UP]: the end-user signs up, and the purpose is
 * settled once the session holds an account, however it came to hold it — an end-user signing in to an existing
 * account where the sign-in step serves the sign-up settles it too.
 *
 * What tells it from [SignInInteractiveFlowPurposeHandler] is the step it presents; the account a credential
 * establishes is applied by [AccountEstablishingCredentialApplier] alike, and the second factor that account calls
 * for is its follow-up alike.
 */
@Singleton
class SignUpInteractiveFlowPurposeHandler(
    @Inject private val mfaManager: InteractiveFlowSessionMfaManager,
) : InteractiveFlowPurposeHandler {

    override val purpose = InteractiveFlowPurpose.SIGN_UP

    override suspend fun nextStepOrNull(session: OnGoingInteractiveFlowSession): InteractiveFlowStep? {
        return if (session.userId == null) InteractiveFlowStep.SignUp else null
    }

    override suspend fun followUpPurposes(session: OnGoingInteractiveFlowSession): List<InteractiveFlowPurpose> {
        return mfaManager.getFollowUpPurposes(session)
    }

    /**
     * Nothing: the account it settles is the session's own user, which the admin API publishes beside it, and
     * whether it was signed up is the session's own `signed_up`.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> = emptyList()
}
