package com.sympauthy.business.flow.step.signin.manager

import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.mfa.manager.InteractiveFlowSessionMfaManager
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PreparedUndo
import com.sympauthy.business.flow.step.passwordreset.manager.PasswordResetInteractiveFlowStepManager
import com.sympauthy.business.flow.step.reauthentication.manager.ReauthenticationInteractiveFlowStepManager
import com.sympauthy.business.user.manager.ProvisionalAccountManager
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * What going back over [InteractiveFlowStep.SIGN_IN] or [InteractiveFlowStep.SIGN_UP] undoes: the account the
 * end-user signed in to or signed up with. The two steps establish an account alike, as
 * [AccountEstablishingCredentialApplier] applies a credential for both, and are undone alike.
 */
@Singleton
class AccountEstablishingStepUndoer(
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val mfaManager: InteractiveFlowSessionMfaManager,
    @Inject private val passwordResetManager: PasswordResetInteractiveFlowStepManager,
    @Inject private val reauthenticationManager: ReauthenticationInteractiveFlowStepManager,
    @Inject private val provisionalAccountManager: ProvisionalAccountManager
) {

    /**
     * Undo the account the step establishing it gave [session]: unset it, with the second factor the session went
     * through for it, and discard it where the session signed it up.
     *
     * [PreparedUndo.Pass] where the end-user established nothing on the step: the session holds no account, or a gate
     * in front of the step gave it the one it holds — a reset's code, a re-authentication's proof — which that gate
     * undoes.
     */
    suspend fun prepareUndo(session: OnGoingInteractiveFlowSession): PreparedUndo {
        val userId = session.userId ?: return PreparedUndo.Pass
        if (isProvenByPasswordReset(session) || isProvenByReauthentication(session)) {
            return PreparedUndo.Pass
        }
        return PreparedUndo.Apply { undone ->
            val signedUp = undone.signedUp
            val signedOut = sessionManager.unsetAuthenticatedUserId(mfaManager.withdrawSecondFactor(undone))
            // Once the session no longer names it, since the session refers to the account it holds.
            if (signedUp) provisionalAccountManager.discard(signedOut, userId)
            signedOut
        }
    }

    private suspend fun isProvenByPasswordReset(session: OnGoingInteractiveFlowSession): Boolean {
        if (InteractiveFlowStep.PASSWORD_RESET !in session.steps) return false
        val passwordReset = passwordResetManager.fetchPasswordResetOrNull(session) ?: return false
        return passwordReset.codeProvenDate != null && passwordReset.userId == session.userId
    }

    private suspend fun isProvenByReauthentication(session: OnGoingInteractiveFlowSession): Boolean {
        if (InteractiveFlowStep.REAUTHENTICATION !in session.steps) return false
        return reauthenticationManager.fetchReauthenticationOrNull(session)?.primaryCredentialProven == true
    }
}
