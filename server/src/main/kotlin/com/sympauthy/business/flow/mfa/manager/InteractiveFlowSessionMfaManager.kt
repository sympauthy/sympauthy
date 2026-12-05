package com.sympauthy.business.flow.mfa.manager

import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.mfachallenge.manager.InteractiveFlowSessionMfaChallengeManager
import com.sympauthy.business.flow.step.mfaenrollment.manager.InteractiveFlowSessionMfaEnrollmentManager
import com.sympauthy.business.mfa.manager.TotpManager
import com.sympauthy.config.model.MfaConfig
import com.sympauthy.config.model.orThrow
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * Manager deciding which second factor the account an interactive flow session established calls for, and whether
 * the session has passed it.
 *
 * Passing the second factor is the enrollment's and the challenge's, owned by
 * [InteractiveFlowSessionMfaEnrollmentManager] and [InteractiveFlowSessionMfaChallengeManager]; this only says which
 * of them the session goes through, as the follow-up of the step that established its account.
 */
@Singleton
class InteractiveFlowSessionMfaManager(
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val uncheckedMfaConfig: MfaConfig,
    @Inject private val totpManager: TotpManager,
) {

    /**
     * The second factor to insert right after the step that established the account of [session], or empty where
     * the account calls for none or an MFA step is already on the session.
     */
    suspend fun getFollowUpSteps(session: OnGoingInteractiveFlowSession): List<InteractiveFlowStep> {
        val hasMfaStep = session.steps.any {
            it == InteractiveFlowStep.MFA_ENROLLMENT || it == InteractiveFlowStep.MFA_CHALLENGE
        }
        if (hasMfaStep) return emptyList()
        return listOfNotNull(getRequiredMfaStepOrNull(session))
    }

    /**
     * Whether the account of [session] calls for a second factor the session has not passed yet. False for a
     * session holding no account.
     */
    suspend fun isMfaPending(session: OnGoingInteractiveFlowSession): Boolean {
        return !session.mfaPassed && getRequiredMfaStepOrNull(session) != null
    }

    /**
     * Return the MFA step the account of [session] calls for, or null when it calls for none. Evaluated only when
     * MFA is enabled (TOTP configured):
     * - the account is already enrolled -> [InteractiveFlowStep.MFA_CHALLENGE] (takes precedence over required)
     * - the account signed up during this session -> [InteractiveFlowStep.MFA_ENROLLMENT] (skippable iff MFA
     *   is not required)
     * - MFA is required and the account is not enrolled -> [InteractiveFlowStep.MFA_ENROLLMENT] (forced)
     * - otherwise (sign-in, not enrolled, not required) -> null
     *
     * Null as well for a session holding no account yet.
     */
    internal suspend fun getRequiredMfaStepOrNull(session: OnGoingInteractiveFlowSession): InteractiveFlowStep? {
        val mfaConfig = uncheckedMfaConfig.orThrow()
        if (!mfaConfig.enabled) return null
        session.userId ?: return null
        val enrolled = totpManager.isEnrolled(sessionManager.getUser(session))
        return when {
            enrolled -> InteractiveFlowStep.MFA_CHALLENGE
            session.signedUp -> InteractiveFlowStep.MFA_ENROLLMENT
            mfaConfig.required -> InteractiveFlowStep.MFA_ENROLLMENT
            else -> null
        }
    }
}
