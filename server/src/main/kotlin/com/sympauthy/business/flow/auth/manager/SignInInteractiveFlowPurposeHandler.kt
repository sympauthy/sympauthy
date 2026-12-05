package com.sympauthy.business.flow.auth.manager

import com.sympauthy.business.flow.manager.InteractiveFlowPurposeHandler
import com.sympauthy.business.flow.mfa.manager.InteractiveFlowSessionMfaManager
import com.sympauthy.business.flow.model.DebugInformation
import com.sympauthy.business.flow.model.InteractiveFlowPurpose
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.SIGN_IN_ANY_ACCOUNT
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * [InteractiveFlowPurposeHandler] for [InteractiveFlowPurpose.SIGN_IN]: the end-user signs in to any account, and
 * the purpose is settled once the session holds one, however it came to hold it.
 *
 * A credential verified on the sign-in step is applied by [AccountEstablishingCredentialApplier]; this handler only
 * reads whether the session holds an account, and declares the second factor that account calls for as its
 * follow-up, so the end-user passes it before anything after the sign-in runs.
 */
@Singleton
class SignInInteractiveFlowPurposeHandler(
    @Inject private val mfaManager: InteractiveFlowSessionMfaManager,
) : InteractiveFlowPurposeHandler {

    override val purpose = InteractiveFlowPurpose.SIGN_IN

    override suspend fun nextStepOrNull(session: OnGoingInteractiveFlowSession): InteractiveFlowStep? {
        return if (session.userId == null) SIGN_IN_ANY_ACCOUNT else null
    }

    override suspend fun followUpPurposes(session: OnGoingInteractiveFlowSession): List<InteractiveFlowPurpose> {
        return mfaManager.getFollowUpPurposes(session)
    }

    /**
     * Nothing: the account it settles is the session's own user, which the admin API publishes beside it.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> = emptyList()
}
