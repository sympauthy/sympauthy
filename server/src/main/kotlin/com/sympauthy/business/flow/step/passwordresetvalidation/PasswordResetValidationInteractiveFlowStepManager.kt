package com.sympauthy.business.flow.step.passwordresetvalidation

import com.sympauthy.business.audit.AuditFailure
import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.acceptsAnyUser
import com.sympauthy.business.flow.recordAttemptOfDeclaredKind
import com.sympauthy.business.flow.step.passwordreset.InteractiveFlowSessionStepPasswordReset
import com.sympauthy.business.flow.step.passwordreset.PasswordResetInteractiveFlowStepManager
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.securitycontext.ObservedRequest
import com.sympauthy.business.securitycontext.UserSecurityContextManager
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserManager
import com.sympauthy.business.user.UserStatus
import com.sympauthy.business.validationcode.ValidationCodeManager
import com.sympauthy.business.validationcode.ValidationCodeReason
import com.sympauthy.platform.telemetry.AuthenticationMetrics
import com.sympauthy.platform.telemetry.AuthenticationMetrics.Companion.PASSWORD
import com.sympauthy.platform.telemetry.AuthenticationMetrics.Companion.RESET
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.UUID

/**
 * Manager of the password reset code step: the end-user proving, with the code a reset sent, the account holding the
 * identifier they asked a reset for — which signs that account in, as a password sign-in does.
 *
 * Asking for the code, and asking for it again, is [PasswordResetInteractiveFlowStepManager]'s, whose record
 * this reads.
 */
@Singleton
open class PasswordResetValidationInteractiveFlowStepManager(
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager,
    @Inject private val passwordResetManager: PasswordResetInteractiveFlowStepManager,
    @Inject private val userManager: UserManager,
    @Inject private val validationCodeManager: ValidationCodeManager,
    @Inject private val userSecurityContextManager: UserSecurityContextManager,
    @Inject private val authenticationMetrics: AuthenticationMetrics,
    @Inject private val auditManager: AuditManager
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
     * A wrong code typed for an account is recorded as a failed Password Reset of it.
     *
     * Throws the recoverable `flow.password.reset.invalid_code` where [code] matches no code sent to that account
     * in [session], matches one that has expired, or where no code was sent at all — the identifier typed being
     * one no account holds, or one whose account may not be reset — so that the code page answers no more than
     * the page before it. Throws the internal `flow.password.reset.disabled` where [flow] offers [session] no
     * reset.
     */
    suspend fun validateCode(
        session: OnGoingInteractiveFlowSession,
        flow: InteractiveFlow,
        code: String?,
        observedRequest: ObservedRequest
    ): InteractiveFlowSession = authenticationMetrics.recordAttemptOfDeclaredKind(
        PASSWORD, null, RESET
    ) { declareKind ->
        passwordResetManager.checkOffered(session, flow)
        val passwordReset = passwordResetManager.fetchCarriedPasswordResetOrNull(session)
        if (passwordReset == null || !session.acceptsAnyUser) {
            declareKind(null)
            return@recordAttemptOfDeclaredKind session
        }

        val user = findProvenUserOrNull(session, passwordReset, code)
        if (user == null) {
            throw recoverableBusinessExceptionOf(
                detailsId = "flow.password.reset.invalid_code",
                descriptionId = "description.flow.password.reset.invalid_code"
            )
        }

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
        passwordReset: InteractiveFlowSessionStepPasswordReset,
        user: User
    ): OnGoingInteractiveFlowSession {
        val authenticated = sessionManager.setAuthenticatedUserId(session, user.id)
        authorizationManager.setAuthenticationDate(authenticated, passwordId = null)
        passwordResetManager.markCodeProven(authenticated, passwordReset)
        // A code proves the account once: one typed again would prove nothing a second session could use.
        validationCodeManager.revokeValidationCodes(findResetCodes(session, user.id))
        return authenticated
    }

    /**
     * Return the account [passwordReset] sent a code to where [code] is one of the codes it was sent in [session]
     * and has not expired, and where the account may still be reset. Otherwise, return null.
     *
     * A [code] matching none of them is recorded as a failed Password Reset of that account, and a code proving an
     * account no longer enabled as one refused for it. A blank code and an expired one prove nothing either way,
     * and record nothing, and neither does a code typed for an identifier no account holds: it names nobody.
     */
    private suspend fun findProvenUserOrNull(
        session: OnGoingInteractiveFlowSession,
        passwordReset: InteractiveFlowSessionStepPasswordReset,
        code: String?
    ): User? {
        val userId = passwordReset.userId ?: return null
        if (code.isNullOrBlank()) return null
        val matching = findResetCodes(session, userId).firstOrNull { it.code == code }
        if (matching == null) {
            auditManager.recordFailedPasswordReset(userId, AuditFailure.INVALID_CREDENTIALS)
            return null
        }
        if (matching.expired) return null
        val user = userManager.findByIdOrNull(userId) ?: return null
        if (user.status != UserStatus.ENABLED) {
            auditManager.recordFailedPasswordReset(userId, AuditFailure.ACCOUNT_DISABLED)
            return null
        }
        return user
    }

    private suspend fun findResetCodes(session: InteractiveFlowSession, userId: UUID) =
        validationCodeManager.findCodeForReasonsDuringSession(
            session = session,
            reasons = listOf(ValidationCodeReason.RESET_PASSWORD),
            includesExpired = true
        ).filter { it.userId == userId }
}
