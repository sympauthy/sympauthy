package com.sympauthy.business.flow.step.passwordresetvalidation.manager

import com.sympauthy.business.flow.manager.InteractiveFlowStepHandler
import com.sympauthy.business.flow.model.DebugInformation
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PreparedUndo
import com.sympauthy.business.flow.step.passwordreset.manager.PasswordResetInteractiveFlowStepManager
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * [InteractiveFlowStepHandler] for the [InteractiveFlowStep.PASSWORD_RESET_VALIDATION] gate: the end-user proves,
 * on the reset code page ([InteractiveFlowStepPage.ResetPasswordValidate]), the account a reset sent a code to.
 *
 * Proving it establishes the session's user, through [PasswordResetValidationInteractiveFlowStepManager], so the
 * flow then goes on as after a password sign-in, its second factor included.
 */
@Singleton
class PasswordResetValidationInteractiveFlowStepHandler(
    @Inject private val passwordResetManager: PasswordResetInteractiveFlowStepManager,
) : InteractiveFlowStepHandler {

    override val step = InteractiveFlowStep.PASSWORD_RESET_VALIDATION

    /**
     * The code page until a code proves the account. A session whose user was established otherwise — the end-user
     * went back and signed in before proving any code — needs it no more, and neither does one carrying no reset.
     */
    override suspend fun nextPageOrNull(session: OnGoingInteractiveFlowSession): InteractiveFlowStepPage? {
        val passwordReset = passwordResetManager.fetchPasswordResetOrNull(session) ?: return null
        return if (passwordReset.codeProvenDate == null && session.userId == null) {
            InteractiveFlowStepPage.ResetPasswordValidate
        } else {
            null
        }
    }

    /**
     * The reset is withdrawn, as [PasswordResetInteractiveFlowStepManager.withdrawReset] does, rather than its code
     * page shown again: the code that proved the account proves it once. [PreparedUndo.Pass] where no code proved the
     * session's account.
     */
    override suspend fun prepareUndo(session: OnGoingInteractiveFlowSession): PreparedUndo {
        val passwordReset = passwordResetManager.fetchPasswordResetOrNull(session)
        if (passwordReset?.codeProvenDate == null || passwordReset.userId != session.userId) {
            return PreparedUndo.Pass
        }
        return PreparedUndo.Apply(passwordResetManager::withdrawReset)
    }

    /**
     * When a code proved the account.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> {
        val passwordReset = passwordResetManager.fetchPasswordResetOrNull(session)
        return listOf(DebugInformation.Date("code_proven_at", passwordReset?.codeProvenDate))
    }
}
