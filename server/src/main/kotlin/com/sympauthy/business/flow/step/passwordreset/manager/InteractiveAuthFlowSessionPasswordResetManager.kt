package com.sympauthy.business.flow.step.passwordreset.manager

import com.sympauthy.business.flow.step.signin.manager.InteractiveAuthFlowSessionPasswordManager
import com.sympauthy.business.claim.manager.CollectedClaimManager
import com.sympauthy.business.claim.model.OpenIdConnectClaimId
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.manager.recordAttemptOfDeclaredKind
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.step.passwordreset.model.InteractiveFlowSessionPasswordReset
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.acceptsAnyUser
import com.sympauthy.business.flow.model.establishingStepOrNull
import com.sympauthy.business.flow.type.oauth2authorize.manager.InteractiveFlowSessionOAuth2Manager
import com.sympauthy.business.password.manager.PasswordManager
import com.sympauthy.business.password.manager.PasswordResetMessageSender
import com.sympauthy.business.provider.manager.ProviderClaimsManager
import com.sympauthy.business.provider.manager.ProviderManager
import com.sympauthy.business.provider.model.EnabledProvider
import com.sympauthy.business.securitycontext.manager.UserSecurityContextManager
import com.sympauthy.business.securitycontext.model.ObservedRequest
import com.sympauthy.business.user.manager.UserManager
import com.sympauthy.business.user.model.User
import com.sympauthy.business.user.model.UserStatus
import com.sympauthy.business.validationcode.manager.ValidationCodeGenerator
import com.sympauthy.business.validationcode.manager.ValidationCodeManager
import com.sympauthy.business.validationcode.model.ValidationCode
import com.sympauthy.business.validationcode.model.ValidationCodeMedia
import com.sympauthy.business.validationcode.model.ValidationCodeReason
import com.sympauthy.config.model.AdvancedConfig
import com.sympauthy.config.model.orThrow
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics.Companion.PASSWORD
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics.Companion.RESET
import com.sympauthy.platform.util.min
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.time.LocalDateTime
import java.util.*

/**
 * Manager in charge of an end-user resetting, from the sign-in step of an interactive auth flow, a password they
 * forgot: asking for a code, proving the account with it, and choosing the new password.
 *
 * **Every identifier is answered alike**, whatever account holds it, if any; only what reaches an inbox differs,
 * as [prepareResetMail] decides. Why is `docs/design/passwords.md`.
 *
 * The new password is held on the session's reset record until the session completes, which is when
 * [com.sympauthy.business.flow.step.passwordreset.manager.PasswordResetInteractiveFlowStepHandler] applies it.
 */
@Singleton
open class InteractiveAuthFlowSessionPasswordResetManager(
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val oauth2Manager: InteractiveFlowSessionOAuth2Manager,
    @Inject private val passwordResetManager: InteractiveFlowSessionPasswordResetManager,
    @Inject private val passwordFlowManager: InteractiveAuthFlowSessionPasswordManager,
    @Inject private val passwordManager: PasswordManager,
    @Inject private val messageSender: PasswordResetMessageSender,
    @Inject private val collectedClaimManager: CollectedClaimManager,
    @Inject private val userManager: UserManager,
    @Inject private val providerClaimsManager: ProviderClaimsManager,
    @Inject private val providerManager: ProviderManager,
    @Inject private val validationCodeGenerator: ValidationCodeGenerator,
    @Inject private val validationCodeManager: ValidationCodeManager,
    @Inject private val userSecurityContextManager: UserSecurityContextManager,
    @Inject private val uncheckedAdvancedConfig: AdvancedConfig,
    @Inject private val authenticationMetrics: AuthenticationMetrics
) {

    /**
     * Whether [flow] offers a reset: it names its reset pages, this server can send mail, and the end-user can
     * sign in with a password at all.
     */
    fun isOffered(flow: InteractiveFlow): Boolean =
        flow.resetPassword != null && messageSender.enabled && passwordFlowManager.signInEnabled

    /**
     * Throws the internal `flow.password.reset.disabled` unless [flow] [offers][isOffered] a reset: a reset step
     * is reached only through a link the sign-in step gives where it does.
     */
    fun checkOffered(flow: InteractiveFlow) {
        if (!isOffered(flow)) {
            throw internalBusinessExceptionOf("flow.password.reset.disabled")
        }
    }

    /**
     * Start resetting, in [session] of [flow], the password of whichever account holds [login], and return the
     * session with the [InteractiveFlowStep.PASSWORD_RESET] gate in front of the step the sign-in step is
     * serving — the one the session carries to establish its account.
     *
     * A code goes to the proven email address of that account where it is enabled and holds a password. Asked
     * again, for another identifier or the same one, the reset starts over: a code sent before proves only the
     * account it was sent to, and only while that account is the one asked for.
     *
     * Asking again is held to the delay [resendCode] is, for the reason `docs/design/passwords.md` gives. Asked too
     * soon, nothing is sent: the same identifier keeps the reset as it was, and another is recorded with no code
     * sent, so that a resend once the delay has passed goes to it.
     *
     * Throws the recoverable `flow.password.reset.missing_login` where [login] is blank, and the internal
     * `flow.password.reset.disabled` where [flow] offers no reset. A session whose user is already established,
     * or that carries no step establishing one, is answered unchanged: asking for a code does not apply there.
     *
     * The gate it inserts, the record of the reset, the code where there is one, and the mail commit together, as
     * [startReset] says. The providers a notice may name are listed before that transaction opens: listing one
     * waits on its discovery document until it first resolves, and a transaction held across that wait holds
     * its locks for as long as a remote server takes to answer.
     */
    open suspend fun requestCode(
        session: OnGoingInteractiveFlowSession,
        flow: InteractiveFlow,
        login: String?
    ): InteractiveFlowSession {
        checkOffered(flow)
        return startReset(session, login, providerManager.listEnabledProviders())
    }

    /**
     * What [requestCode] does once [flow] is known to offer a reset, naming in a notice only the providers of
     * [enabledProviders].
     *
     * It is one transaction: the gate it inserts, the record of the reset, the code where there is one, and the
     * mail commit together. The record is what the next request's delay counts from, whatever it sent, so a mail
     * leaving without it would let the next request send another at once; and a code stored without its mail, or
     * a mail carrying a code never stored, holds the person to a code nobody can type.
     */
    @Transactional
    internal open suspend fun startReset(
        session: OnGoingInteractiveFlowSession,
        login: String?,
        enabledProviders: List<EnabledProvider>
    ): InteractiveFlowSession {
        val establishingStep = session.establishingStepOrNull
        if (!session.acceptsAnyUser || establishingStep == null) return session
        if (login.isNullOrBlank()) {
            throw recoverableBusinessExceptionOf(
                detailsId = "flow.password.reset.missing_login",
                descriptionId = "description.flow.password.reset.missing_login"
            )
        }
        val gated = if (InteractiveFlowStep.PASSWORD_RESET in session.steps) {
            session
        } else {
            sessionManager.insertStepBefore(
                session = session,
                step = InteractiveFlowStep.PASSWORD_RESET,
                beforeStep = establishingStep
            )
        }
        val previous = passwordResetManager.fetchPasswordResetOrNull(gated)
        if (previous != null && !canResend(gated, previous)) {
            if (previous.login != login) {
                passwordResetManager.savePasswordReset(gated, login, userId = null, previous.requestedDate)
            }
            return gated
        }
        val mail = prepareResetMail(gated, login, enabledProviders)
        passwordResetManager.savePasswordReset(gated, login, mail.userId)
        sendResetMail(mail)
        return gated
    }

    /**
     * Send the code, or the notice, the reset of [login] in [session] calls for once more, where
     * `advanced.validation-code.resend-delay` has passed since the last was asked for, and return whether one
     * was asked for again, beside the record as it now stands.
     *
     * The delay runs whatever the last request sent, nothing included, so that how soon another may be asked for
     * says nothing about the account. Where no delay is configured, another may be asked for once the code would
     * have expired.
     *
     * Throws the internal `flow.password.reset.disabled` where [flow] offers no reset. Nothing is asked for again
     * where [session] has no reset, one whose code has proven the account already, or one whose user is
     * established otherwise: the reset is resolved there, and a code would prove nothing.
     *
     * The providers a notice may name are listed before its transaction opens, for the reason [requestCode]
     * gives.
     */
    open suspend fun resendCode(
        session: OnGoingInteractiveFlowSession,
        flow: InteractiveFlow
    ): ResendResult {
        checkOffered(flow)
        return restartReset(session, providerManager.listEnabledProviders())
    }

    /**
     * What [resendCode] does once its flow is known to offer a reset, naming in a notice only the providers of
     * [enabledProviders].
     *
     * It is one transaction, for the reason [startReset] gives.
     */
    @Transactional
    internal open suspend fun restartReset(
        session: OnGoingInteractiveFlowSession,
        enabledProviders: List<EnabledProvider>
    ): ResendResult {
        val passwordReset = passwordResetManager.fetchPasswordResetOrNull(session)
        if (
            passwordReset == null ||
            passwordReset.codeProvenDate != null ||
            !session.acceptsAnyUser ||
            !canResend(session, passwordReset)
        ) {
            return ResendResult(resent = false, passwordReset = passwordReset)
        }
        val mail = prepareResetMail(session, passwordReset.login, enabledProviders)
        val saved = passwordResetManager.savePasswordReset(session, passwordReset.login, mail.userId)
        sendResetMail(mail)
        return ResendResult(resent = true, passwordReset = saved)
    }

    /**
     * Return when another code may be asked for the reset [passwordReset] holds, or null where it may be once the
     * code would have expired, `advanced.validation-code.resend-delay` configuring no delay.
     */
    fun getResendDate(passwordReset: InteractiveFlowSessionPasswordReset): LocalDateTime? {
        return uncheckedAdvancedConfig.orThrow().validationCode.resendDelay?.let(passwordReset.requestedDate::plus)
    }

    private fun canResend(
        session: OnGoingInteractiveFlowSession,
        passwordReset: InteractiveFlowSessionPasswordReset
    ): Boolean {
        val now = LocalDateTime.now()
        val resendDate = getResendDate(passwordReset)
        if (resendDate != null) return !now.isBefore(resendDate)
        val expiration = uncheckedAdvancedConfig.orThrow().validationCode.expiration
        return !now.isBefore(min(session.expirationDate, passwordReset.requestedDate.plus(expiration)))
    }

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
        checkOffered(flow)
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
        checkOffered(flow)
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

    /**
     * Return what a reset of [login] in [session] calls for, generating the code where it is one, without sending
     * anything.
     *
     * - An account that is enabled, has a proven email address and holds a password is sent a code there.
     * - An account that is enabled, has a proven email address and holds no password is told there that it signs
     *   in through its providers, those of [enabledProviders].
     * - An email address no account uses is told that none does.
     * - Anything else is sent nothing: an account disabled or without a proven address, and an identifier that
     *   is not an email address.
     */
    private suspend fun prepareResetMail(
        session: OnGoingInteractiveFlowSession,
        login: String,
        enabledProviders: List<EnabledProvider>
    ): ResetMail {
        val folded = collectedClaimManager.getIdentifierFoldedValuesOf(login)
        val user = userManager.findByAnyIdentifierClaimValue(folded)
        if (user == null) {
            // To the address as an account would hold it, not as it was typed.
            return collectedClaimManager.getIdentifierCleanedValueOrNull(OpenIdConnectClaimId.EMAIL, login)
                ?.let(ResetMail::NoAccount)
                ?: ResetMail.None
        }
        if (user.status != UserStatus.ENABLED) return ResetMail.None
        // An address nobody proved may be a typo, and a code sent there hands the account to its owner.
        val address = collectedClaimManager.findVerifiedEmailOrNull(user.id) ?: return ResetMail.None
        // An expired password is still one to replace, and the account it locks out the one a reset is for.
        if (!passwordManager.hasPassword(user, includesExpired = true)) {
            return ResetMail.NoPassword(address, listLinkedProviderNames(user, enabledProviders))
        }
        val code = validationCodeGenerator.generateValidationCode(
            user = user,
            session = session,
            media = ValidationCodeMedia.EMAIL,
            recipient = address,
            reasons = listOf(ValidationCodeReason.RESET_PASSWORD)
        )
        return ResetMail.Code(address, code, user.id)
    }

    private suspend fun sendResetMail(mail: ResetMail) {
        when (mail) {
            is ResetMail.Code -> messageSender.sendCode(mail.address, mail.code)
            is ResetMail.NoPassword -> messageSender.sendNoPassword(mail.address, mail.providerNames)
            is ResetMail.NoAccount -> messageSender.sendNoAccount(mail.address)
            ResetMail.None -> Unit
        }
    }

    private suspend fun listLinkedProviderNames(user: User, enabledProviders: List<EnabledProvider>): List<String> {
        val linkedProviderIds = providerClaimsManager.findByUserId(user.id).map { it.providerId }.toSet()
        return enabledProviders
            .filter { it.id in linkedProviderIds }
            .map { it.name }
    }

    /**
     * What a reset sends to the identifier asked for, as [prepareResetMail] decided it.
     */
    internal sealed interface ResetMail {
        /**
         * The account a code goes to, or null where none does.
         */
        val userId: UUID? get() = null

        class Code(val address: String, val code: ValidationCode, override val userId: UUID) : ResetMail
        class NoPassword(val address: String, val providerNames: List<String>) : ResetMail
        class NoAccount(val address: String) : ResetMail
        data object None : ResetMail
    }

    data class ResendResult(
        /**
         * True if a code, or the notice standing in for one, was asked for again.
         */
        val resent: Boolean,
        /**
         * The reset as it stands once asked for again, or as it stood where it was not. Null where the session has
         * none.
         */
        val passwordReset: InteractiveFlowSessionPasswordReset?
    )
}
