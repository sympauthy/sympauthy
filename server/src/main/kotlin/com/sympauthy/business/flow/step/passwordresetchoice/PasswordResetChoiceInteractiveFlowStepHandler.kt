package com.sympauthy.business.flow.step.passwordresetchoice

import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepHandler
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowWalkContext
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.PreparedTerminalEffect
import com.sympauthy.business.flow.PreparedUndo
import com.sympauthy.business.flow.step.passwordreset.PasswordResetInteractiveFlowStepManager
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.grant.GrantManager
import com.sympauthy.business.password.PasswordManager
import com.sympauthy.business.password.PasswordResetMessageSender
import com.sympauthy.business.user.UserManager
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.time.LocalDateTime

/**
 * [InteractiveFlowStepHandler] for the [InteractiveFlowStep.PASSWORD_RESET_CHOICE] gate: the end-user, whose account a
 * reset code proved, chooses its new password on the new password page ([InteractiveFlowStepPage.ResetPasswordChoose]).
 *
 * What the reset changes is applied only as the session completes, by this step's terminal effect, so a session
 * abandoned or failed past the code leaves the account as it was.
 */
@Singleton
class PasswordResetChoiceInteractiveFlowStepHandler(
    @Inject private val passwordResetManager: PasswordResetInteractiveFlowStepManager,
    @Inject private val collectedClaimManager: CollectedClaimManager,
    @Inject private val authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager,
    @Inject private val passwordManager: PasswordManager,
    @Inject private val grantManager: GrantManager,
    @Inject private val userManager: UserManager,
    @Inject private val messageSender: PasswordResetMessageSender,
    @Inject private val auditManager: AuditManager
) : InteractiveFlowStepHandler {

    override val step = InteractiveFlowStep.PASSWORD_RESET_CHOICE

    /**
     * The new password page once a code proved the session's account, until a password is chosen. A session whose
     * user is established otherwise, by a sign-in before any code was proven, needs it no more: the reset has nothing
     * to apply there.
     */
    override suspend fun nextPageOrNull(
        session: OnGoingInteractiveFlowSession,
        walkContext: InteractiveFlowWalkContext
    ): InteractiveFlowStepPage? {
        val passwordReset = passwordResetManager.fetchPasswordResetOrNull(session) ?: return null
        return when {
            passwordReset.codeProvenDate == null -> null
            passwordReset.userId != session.userId -> null
            passwordReset.newPassword == null -> InteractiveFlowStepPage.ResetPasswordChoose
            else -> null
        }
    }

    /**
     * The password chosen is dropped, and the new password page asks for one again. [PreparedUndo.Pass] where none
     * was chosen for the session's account.
     */
    override suspend fun prepareUndo(session: OnGoingInteractiveFlowSession): PreparedUndo {
        val passwordReset = passwordResetManager.fetchPasswordResetOrNull(session)
        if (passwordReset?.newPassword == null || passwordReset.userId != session.userId) return PreparedUndo.Pass
        return PreparedUndo.Apply { undone -> undone.also { passwordResetManager.dropChosenPassword(it) } }
    }

    /**
     * When the new password was chosen. Nothing of the password itself is published.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> {
        val passwordReset = passwordResetManager.fetchPasswordResetOrNull(session)
        return listOf(DebugInformation.Date("password_chosen_at", passwordReset?.passwordChosenDate))
    }

    /**
     * Replace the account's passwords with the one chosen, tie the grant an authorization opens to it, revoke the
     * grants the replaced ones opened, and tell the account's proven address its password changed.
     *
     * Its writes are applied before the type's own, which come after every step's: the grant an authorization
     * opens records the new password, and is not among those revoked. The mail is written with them,
     * so it leaves only once the completion has committed, and only for the request that committed it. Nothing is
     * applied for a reset that did not get as far as a new password for the session's user.
     */
    override suspend fun prepareTerminalEffect(session: OnGoingInteractiveFlowSession): PreparedTerminalEffect {
        val passwordReset = passwordResetManager.fetchPasswordResetOrNull(session)
            ?: return PreparedTerminalEffect.None
        val userId = session.userId ?: return PreparedTerminalEffect.None
        val newPassword = passwordReset.newPassword
        if (passwordReset.codeProvenDate == null || passwordReset.userId != userId || newPassword == null) {
            return PreparedTerminalEffect.None
        }
        val user = userManager.findById(userId)
        val address = collectedClaimManager.findVerifiedEmailOrNull(userId)
        val changedAt = LocalDateTime.now()
        return PreparedTerminalEffect.Apply {
            val replacement = passwordManager.replacePasswords(user, newPassword)
            authorizationManager.setPasswordId(session, replacement.passwordId)
            auditManager.recordPasswordReset(user.id)
            grantManager.revokeGrantsByPasswords(user.id, replacement.replacedPasswordIds, changedAt)
            address?.let { messageSender.sendPasswordChanged(it, changedAt) }
        }
    }
}
