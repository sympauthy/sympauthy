package com.sympauthy.business.flow.step.passwordresetvalidation.manager

import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.manager.recordAttemptOfDeclaredKind
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.acceptsAnyUser
import com.sympauthy.business.flow.step.passwordreset.manager.InteractiveAuthFlowSessionPasswordResetManager
import com.sympauthy.business.flow.step.passwordreset.manager.InteractiveFlowSessionPasswordResetManager
import com.sympauthy.business.flow.step.passwordreset.model.InteractiveFlowSessionPasswordReset
import com.sympauthy.business.flow.type.oauth2authorize.manager.InteractiveFlowSessionOAuth2Manager
import com.sympauthy.business.securitycontext.manager.UserSecurityContextManager
import com.sympauthy.business.securitycontext.model.ObservedRequest
import com.sympauthy.business.user.manager.UserManager
import com.sympauthy.business.user.model.User
import com.sympauthy.business.user.model.UserStatus
import com.sympauthy.business.validationcode.manager.ValidationCodeManager
import com.sympauthy.business.validationcode.model.ValidationCodeReason
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics.Companion.PASSWORD
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics.Companion.RESET
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.UUID

/**
 * Manager of the password reset code step: the end-user proving, with the code a reset sent, the account holding the
 * identifier they asked a reset for — which signs that account in, as a password sign-in does.
 *
 * Asking for the code, and asking for it again, is [InteractiveAuthFlowSessionPasswordResetManager]'s, whose record
 * this reads.
 */
@Singleton
open class InteractiveFlowSessionPasswordResetValidationManager(
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val oauth2Manager: InteractiveFlowSessionOAuth2Manager,
    @Inject private val resetManager: InteractiveAuthFlowSessionPasswordResetManager,
    @Inject private val passwordResetManager: InteractiveFlowSessionPasswordResetManager,
    @Inject private val userManager: UserManager,
    @Inject private val validationCodeManager: ValidationCodeManager,
    @Inject private val userSecurityContextManager: UserSecurityContextManager,
    @Inject private val authenticationMetrics: AuthenticationMetrics
) {

    /**
     * Prove, with the [code] the end-user typed, the account the reset of [session] sent a code to, and return the
     * session that account now signs in.
     *
     * The code proves the account as a password sign-in does: the session's user is established, the place the
     * request came from, [observedRequest], is marked as one a credential was proven at, and the moment is the
     * authorization's authentication date. No password is tied to it yet; the new one is, once it is written.
     *
     * Recorded as an attempt of `kind` `reset`, unless it reached a session where proving the account no longer
     * applies, which authenticates nobody.
     *
     * Throws the recoverable `flow.password.reset.invalid_code` where [code] matches no code sent to that account
     * in [session], matches one that has expired, or where no code was sent at all — the identifier typed being
     * one no account holds, or one whose account may not be reset — so that the code page answers no more than
     * the page before it. Throws the internal `flow.password.reset.disabled` where [flow] offers no reset.
     */
    suspend fun validateCode(
        session: OnGoingInteractiveFlowSession,
        flow: InteractiveFlow,
        code: String?,
        observedRequest: ObservedRequest
    ): InteractiveFlowSession = authenticationMetrics.recordAttemptOfDeclaredKind(
        PASSWORD, null, RESET
    ) { declareKind ->
        resetManager.checkOffered(flow)
        val passwordReset = passwordResetManager.fetchPasswordResetOrNull(session)
        if (passwordReset == null || !session.acceptsAnyUser) {
            declareKind(null)
            return@recordAttemptOfDeclaredKind session
        }

        val user = findProvenUserOrNull(session, passwordReset, code) ?: throw recoverableBusinessExceptionOf(
            detailsId = "flow.password.reset.invalid_code",
            descriptionId = "description.flow.password.reset.invalid_code"
        )

        // Stamped before the flow advances, as a password sign-in stamps it: completing the flow folds it. Outside
        // the transaction below, since the stamp fails quietly and a failed statement aborts a transaction on
        // PostgreSQL.
        userSecurityContextManager.markProven(session.id, observedRequest)
        signInProvenAccount(session, passwordReset, user)
    }

    /**
     * Sign the account [user] that a code proved into [session], dating the authentication now, and record the code
     * of [passwordReset] proven.
     *
     * The sign-in and the proven code are written all or none: a session signed in with no code recorded proven
     * would resolve the reset with no new password, and carry on signed in by the code alone.
     */
    @Transactional
    internal open suspend fun signInProvenAccount(
        session: OnGoingInteractiveFlowSession,
        passwordReset: InteractiveFlowSessionPasswordReset,
        user: User
    ): OnGoingInteractiveFlowSession {
        val authenticated = sessionManager.setAuthenticatedUserId(session, user.id)
        oauth2Manager.setAuthenticationDate(authenticated, passwordId = null)
        passwordResetManager.markCodeProven(authenticated, passwordReset)
        // A code proves the account once: one typed again would prove nothing a second session could use.
        validationCodeManager.revokeValidationCodes(findResetCodes(session, user.id))
        return authenticated
    }

    /**
     * Return the account [passwordReset] sent a code to where [code] is one of the codes it was sent in [session]
     * and has not expired, and where the account may still be reset. Otherwise, return null.
     */
    private suspend fun findProvenUserOrNull(
        session: OnGoingInteractiveFlowSession,
        passwordReset: InteractiveFlowSessionPasswordReset,
        code: String?
    ): User? {
        val userId = passwordReset.userId ?: return null
        if (code.isNullOrBlank()) return null
        val matching = findResetCodes(session, userId).firstOrNull { it.code == code } ?: return null
        if (matching.expired) return null
        return userManager.findByIdOrNull(userId)?.takeIf { it.status == UserStatus.ENABLED }
    }

    private suspend fun findResetCodes(session: InteractiveFlowSession, userId: UUID) =
        validationCodeManager.findCodeForReasonsDuringSession(
            session = session,
            reasons = listOf(ValidationCodeReason.RESET_PASSWORD),
            includesExpired = true
        ).filter { it.userId == userId }
}
