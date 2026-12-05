package com.sympauthy.business.flow.step.reauthentication.manager

import com.sympauthy.business.flow.manager.InteractiveFlowStepHandler
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PreparedTerminalEffect
import com.sympauthy.business.flow.model.DebugInformation
import com.sympauthy.business.mfa.manager.TotpManager
import com.sympauthy.business.user.manager.UserManager
import com.sympauthy.config.model.MfaConfig
import com.sympauthy.config.model.orThrow
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * [InteractiveFlowStepHandler] for the [InteractiveFlowStep.REAUTHENTICATION] gate: it makes the end-user
 * prove they control the account its re-authentication record names, before a sensitive step proceeds.
 *
 * It reuses the sign-in step ([InteractiveFlowStepPage.SignIn]), naming the account to prove on it. A credential
 * verified there is applied with **prove, never establish another** semantics by
 * [ReauthenticationCredentialApplier], which records the proof on the session's re-authentication record and so
 * signs the account in where the session has no user yet. This handler reads that record to decide whether the
 * sign-in step is still needed, and once the flow completes, to move the person's last authentication to the
 * moment it holds.
 *
 * When the account is MFA-enrolled, a fresh [InteractiveFlowStep.MFA_CHALLENGE] is inserted as a follow-up
 * (like [com.sympauthy.business.flow.step.signin.manager.SignInInteractiveFlowStepHandler] does) so
 * re-authentication is at least as strong as the account's own login.
 */
@Singleton
class ReauthenticationInteractiveFlowStepHandler(
    @Inject private val reauthenticationManager: InteractiveFlowSessionReauthenticationManager,
    @Inject private val uncheckedMfaConfig: MfaConfig,
    @Inject private val totpManager: TotpManager,
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val userManager: UserManager,
) : InteractiveFlowStepHandler {

    override val step = InteractiveFlowStep.REAUTHENTICATION

    /**
     * The sign-in step, as the account the gate names, until a credential proves it. Nothing lets the end-user
     * leave it to sign up or reset a password: either would give the session an account other than the one named.
     */
    override suspend fun nextPageOrNull(session: OnGoingInteractiveFlowSession): InteractiveFlowStepPage? {
        val reauthentication = reauthenticationManager.fetchReauthenticationOrNull(session)
        if (reauthentication?.primaryCredentialProven == true) return null
        return InteractiveFlowStepPage.SignIn(
            userId = reauthentication?.userId,
            signUpAllowed = false,
            passwordResetAllowed = false
        )
    }

    /**
     * Which account the gate asks the end-user to prove, and the moment its primary credential was proven. The
     * second factor this gate inserts is a step of its own and describes itself.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> {
        val reauthentication = reauthenticationManager.fetchReauthenticationOrNull(session)
        return listOf(
            DebugInformation.Text("user_id", reauthentication?.userId?.toString()),
            DebugInformation.Date(
                "primary_credential_proven_at",
                reauthentication?.primaryCredentialProvenDate
            )
        )
    }

    /**
     * Once the primary credential is proven, require a fresh TOTP challenge when the account is MFA-enrolled, by
     * declaring [InteractiveFlowStep.MFA_CHALLENGE] as a follow-up. Empty when MFA is disabled, the account is
     * not enrolled, or an MFA step is already present.
     */
    override suspend fun followUpSteps(session: OnGoingInteractiveFlowSession): List<InteractiveFlowStep> {
        val hasMfaStep = session.steps.any {
            it == InteractiveFlowStep.MFA_ENROLLMENT || it == InteractiveFlowStep.MFA_CHALLENGE
        }
        if (hasMfaStep) return emptyList()
        val mfaConfig = uncheckedMfaConfig.orThrow()
        if (!mfaConfig.enabled) return emptyList()
        session.userId ?: return emptyList()
        val enrolled = totpManager.isEnrolled(sessionManager.getUser(session))
        return if (enrolled) listOf(InteractiveFlowStep.MFA_CHALLENGE) else emptyList()
    }

    /**
     * Move the person's last authentication to the moment the gate saw their credential: they proved one, and
     * the flow it guarded is completing, even though that flow opens no grant.
     */
    override suspend fun prepareTerminalEffect(session: OnGoingInteractiveFlowSession): PreparedTerminalEffect {
        val userId = session.userId ?: return PreparedTerminalEffect.None
        val provenDate = reauthenticationManager.fetchReauthenticationOrNull(session)?.primaryCredentialProvenDate
            ?: return PreparedTerminalEffect.None
        return PreparedTerminalEffect.Apply { userManager.markAuthenticated(userId, provenDate) }
    }
}
