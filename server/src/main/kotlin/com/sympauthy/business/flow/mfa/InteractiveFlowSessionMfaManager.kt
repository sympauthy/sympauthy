package com.sympauthy.business.flow.mfa

import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.mfachallenge.MfaChallengeInteractiveFlowStepManager
import com.sympauthy.business.flow.step.mfaenrollment.MfaEnrollmentInteractiveFlowStepManager
import com.sympauthy.business.mfa.MfaMethodType
import com.sympauthy.business.mfa.PasskeyManager
import com.sympauthy.business.mfa.TotpManager
import com.sympauthy.config.mfa.MfaConfig
import com.sympauthy.config.mfa.orThrow
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.UUID

/**
 * Manager deciding which second factor the account an interactive flow session established calls for, and whether
 * the session has passed it.
 *
 * Passing the second factor is the enrollment's and the challenge's, owned by
 * [MfaEnrollmentInteractiveFlowStepManager] and [MfaChallengeInteractiveFlowStepManager]; this only says which
 * of them the session goes through, as the follow-up of the step that established or proved its account.
 */
@Singleton
class InteractiveFlowSessionMfaManager(
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val uncheckedMfaConfig: MfaConfig,
    @Inject private val totpManager: TotpManager,
    @Inject private val passkeyManager: PasskeyManager,
) {

    /**
     * The second factor to insert right after the step that established the account of [session], or empty where
     * the account calls for none, an MFA step is already on the session, or the session passed its second factor
     * already — a passkey signing it in passes it.
     */
    suspend fun getFollowUpSteps(session: OnGoingInteractiveFlowSession): List<InteractiveFlowStep> {
        if (session.mfaPassed || hasMfaStep(session)) return emptyList()
        return listOfNotNull(getRequiredMfaStepOrNull(session))
    }

    /**
     * The challenge to insert right after a step that proves the account of [session] rather than establishing it,
     * as a re-authentication does: [InteractiveFlowStep.MFA_CHALLENGE] where the account is enrolled, or empty where
     * it is not, MFA is disabled, the session holds no account, an MFA step is already on the session, or the session
     * passed its second factor already — a passkey proving the account passes it.
     *
     * Proving an account holds it to the second factor it already has, so this never asks for an enrollment, whether
     * MFA is required or the account signed up in this session.
     */
    suspend fun getChallengeFollowUpSteps(session: OnGoingInteractiveFlowSession): List<InteractiveFlowStep> {
        if (session.mfaPassed || hasMfaStep(session)) return emptyList()
        return if (isEnrolled(session)) listOf(InteractiveFlowStep.MFA_CHALLENGE) else emptyList()
    }

    /**
     * Take out of [session] the second factor it went through for its account — the steps of it the session
     * carries, and the pass it recorded — and return the session as it now stands.
     *
     * For an action undoing the one that established or proved the account: the second factor followed it, and the
     * account the next one gives the session calls for its own. A second factor confirmed is the account's, and
     * stays; only what the session recorded of it goes.
     */
    suspend fun withdrawSecondFactor(session: OnGoingInteractiveFlowSession): OnGoingInteractiveFlowSession {
        val withoutSteps = sessionManager.removeSteps(session, SECOND_FACTOR_STEPS)
        return if (withoutSteps.mfaPassed) sessionManager.unsetMfaPassed(withoutSteps) else withoutSteps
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
     * MFA is enabled (TOTP or passkeys configured):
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
        return when {
            isEnrolled(session) -> InteractiveFlowStep.MFA_CHALLENGE
            session.signedUp -> InteractiveFlowStep.MFA_ENROLLMENT
            mfaConfig.required -> InteractiveFlowStep.MFA_ENROLLMENT
            else -> null
        }
    }

    private fun hasMfaStep(session: OnGoingInteractiveFlowSession): Boolean = session.steps.any {
        it == InteractiveFlowStep.MFA_ENROLLMENT || it == InteractiveFlowStep.MFA_CHALLENGE
    }

    /**
     * The methods enabled on this server, in the order a selection page lists them.
     */
    fun getEnabledMethodTypes(): List<MfaMethodType> {
        val mfaConfig = uncheckedMfaConfig.orThrow()
        return listOfNotNull(
            MfaMethodType.TOTP.takeIf { mfaConfig.totp },
            MfaMethodType.PASSKEY.takeIf { mfaConfig.passkey != null }
        )
    }

    /**
     * The methods enabled on this server that the browser of [session] can use, in the order a selection page lists
     * them: every one, but a passkey where the pages of [session] said their browser cannot use one.
     *
     * What [session] is offered, and never what its account counts as enrolled in: an account holding only a passkey
     * is still enrolled, and may use it from another browser.
     */
    fun getUsableMethodTypes(session: InteractiveFlowSession): List<MfaMethodType> {
        return getEnabledMethodTypes().filter(session::canUse)
    }

    /**
     * The methods enabled on this server that the account [userId] holds, in the order a selection page lists them.
     * A method the account holds while it is disabled is not one it is enrolled in.
     */
    suspend fun findEnrolledMethodTypes(userId: UUID): List<MfaMethodType> {
        return getEnabledMethodTypes().filter { type ->
            when (type) {
                MfaMethodType.TOTP -> totpManager.findEnrolledMethodTypes(userId).isNotEmpty()
                MfaMethodType.PASSKEY -> passkeyManager.isEnrolled(userId)
            }
        }
    }

    /**
     * The methods the account [userId] holds, whether or not each is enabled, as an operator reading a session is
     * told of them.
     */
    suspend fun findHeldMethodTypes(userId: UUID): List<MfaMethodType> {
        return totpManager.findEnrolledMethodTypes(userId) +
            listOfNotNull(MfaMethodType.PASSKEY.takeIf { passkeyManager.isEnrolled(userId) })
    }

    private companion object {
        /**
         * The steps a session goes through for its account's second factor.
         */
        val SECOND_FACTOR_STEPS = setOf(InteractiveFlowStep.MFA_ENROLLMENT, InteractiveFlowStep.MFA_CHALLENGE) +
            ENROLLMENT_STEPS + CHALLENGE_STEPS
    }

    /**
     * Whether the account of [session] has a method enrolled among those enabled. False for a session holding no
     * account.
     */
    private suspend fun isEnrolled(session: OnGoingInteractiveFlowSession): Boolean {
        if (!uncheckedMfaConfig.orThrow().enabled) return false
        val userId = session.userId ?: return false
        return findEnrolledMethodTypes(userId).isNotEmpty()
    }
}
