package com.sympauthy.business.flow.step.passwordresetchoice.manager

import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.passwordreset.manager.InteractiveAuthFlowSessionPasswordResetManager
import com.sympauthy.business.flow.step.passwordreset.manager.InteractiveFlowSessionPasswordResetManager
import com.sympauthy.business.password.manager.PasswordManager
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * Manager of the new password step: the end-user choosing the new password of the account a reset code proved.
 *
 * The password chosen is held, hashed, on the session's reset record until the session completes, which is when
 * [PasswordResetChoiceInteractiveFlowStepHandler] applies it.
 */
@Singleton
class InteractiveFlowSessionPasswordResetChoiceManager(
    @Inject private val resetManager: InteractiveAuthFlowSessionPasswordResetManager,
    @Inject private val passwordResetManager: InteractiveFlowSessionPasswordResetManager,
    @Inject private val passwordManager: PasswordManager
) {

    /**
     * Record the [password] the end-user chose for the account a code proved in [session], and return the session.
     * The account keeps signing in with its own until the session completes.
     *
     * Throws the recoverable `flow.password.reset.missing_password` where [password] is blank, whatever
     * [PasswordManager.hashPassword] refuses it with otherwise, and the internal `flow.password.reset.disabled`
     * where [flow] offers no reset. A session whose reset has no code proven yet is answered unchanged: choosing a
     * password does not apply there.
     */
    suspend fun choosePassword(
        session: OnGoingInteractiveFlowSession,
        flow: InteractiveFlow,
        password: String?
    ): InteractiveFlowSession {
        resetManager.checkOffered(flow)
        val passwordReset = passwordResetManager.fetchPasswordResetOrNull(session)
        if (passwordReset?.codeProvenDate == null || passwordReset.userId != session.userId) return session
        val hashedPassword = passwordManager.hashPassword(
            password,
            missingDetailsId = "flow.password.reset.missing_password",
            missingDescriptionId = "description.flow.password.reset.missing_password"
        )
        passwordResetManager.markPasswordChosen(session, passwordReset, hashedPassword)
        return session
    }
}
