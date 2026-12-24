package com.sympauthy.business.flow.step.passwordreset

import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.claim.OpenIdConnectClaimId
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.acceptsAnyUser
import com.sympauthy.business.flow.establishingStepOrNull
import com.sympauthy.business.flow.mfa.InteractiveFlowSessionMfaManager
import com.sympauthy.business.password.HashedPassword
import com.sympauthy.business.password.PasswordManager
import com.sympauthy.business.password.PasswordResetMessageSender
import com.sympauthy.business.provider.EnabledProvider
import com.sympauthy.business.provider.ProviderClaimsManager
import com.sympauthy.business.provider.ProviderManager
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserManager
import com.sympauthy.business.user.UserStatus
import com.sympauthy.business.validationcode.ValidationCode
import com.sympauthy.business.validationcode.ValidationCodeGenerator
import com.sympauthy.business.validationcode.ValidationCodeMedia
import com.sympauthy.business.validationcode.ValidationCodeReason
import com.sympauthy.config.advanced.AdvancedConfig
import com.sympauthy.config.advanced.orThrow
import com.sympauthy.config.auth.AuthConfig
import com.sympauthy.config.auth.orThrow
import com.sympauthy.data.flow.step.passwordreset.InteractiveFlowSessionStepPasswordResetEntity
import com.sympauthy.data.flow.step.passwordreset.InteractiveFlowSessionStepPasswordResetRepository
import com.sympauthy.platform.lock.LockKey
import com.sympauthy.platform.lock.LockManager
import com.sympauthy.platform.min
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.time.LocalDateTime
import java.util.*

/**
 * Manager of the password reset step: an end-user asking, from the sign-in page of an interactive auth flow, to reset
 * a password they forgot, and asking again for the code it sent. Proving the account with the code and choosing the
 * new password are the steps after it, [InteractiveFlowStep.PASSWORD_RESET_VALIDATION] and
 * [InteractiveFlowStep.PASSWORD_RESET_CHOICE], which read and write the reset record the three share through this
 * manager, its owner.
 *
 * **Every identifier is answered alike**, whatever account holds it, if any; only what reaches an inbox differs,
 * as [prepareResetMail] decides. Why is `docs/design/passwords.md`.
 */
@Singleton
open class PasswordResetInteractiveFlowStepManager(
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val mfaManager: InteractiveFlowSessionMfaManager,
    @Inject private val passwordResetRepository: InteractiveFlowSessionStepPasswordResetRepository,
    @Inject private val passwordResetMapper: InteractiveFlowSessionStepPasswordResetMapper,
    @Inject private val passwordManager: PasswordManager,
    @Inject private val messageSender: PasswordResetMessageSender,
    @Inject private val collectedClaimManager: CollectedClaimManager,
    @Inject private val userManager: UserManager,
    @Inject private val providerClaimsManager: ProviderClaimsManager,
    @Inject private val providerManager: ProviderManager,
    @Inject private val validationCodeGenerator: ValidationCodeGenerator,
    @Inject private val uncheckedAuthConfig: AuthConfig,
    @Inject private val uncheckedAdvancedConfig: AdvancedConfig,
    @Inject private val lockManager: LockManager
) {

    /**
     * Whether [flow] offers [session] a reset: it names its reset pages, this server can send mail, the end-user
     * can sign in with a password at all, and [session] does not establish its account by signing up.
     *
     * A session establishing its account by signing up is one an invitation sends to the sign-up, and a reset
     * would give it the existing account it proves — see `docs/design/interactive-flow.md`.
     */
    fun isOffered(session: InteractiveFlowSession, flow: InteractiveFlow): Boolean =
        session.establishingStepOrNull != InteractiveFlowStep.SIGN_UP &&
            flow.resetPassword != null && messageSender.enabled && uncheckedAuthConfig.orThrow().passwordEnabled

    /**
     * Throws the internal `flow.password.reset.disabled` unless [flow] [offers][isOffered] [session] a reset: a
     * reset step is reached only through a link the sign-in step gives where it does.
     */
    fun checkOffered(session: InteractiveFlowSession, flow: InteractiveFlow) {
        if (!isOffered(session, flow)) {
            throw internalBusinessExceptionOf("flow.password.reset.disabled")
        }
    }

    /**
     * Start resetting, in [session] of [flow], the password of whichever account holds [login], and return the
     * session with the reset's steps — [InteractiveFlowStep.PASSWORD_RESET], which this settles, then
     * [InteractiveFlowStep.PASSWORD_RESET_VALIDATION] and [InteractiveFlowStep.PASSWORD_RESET_CHOICE] — in front of
     * the sign-in the session carries to establish its account.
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
     * `flow.password.reset.disabled` where [flow] offers [session] no reset. A session whose user is already
     * established, or that carries no step establishing one, is answered unchanged: asking for a code does not
     * apply there.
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
        checkOffered(session, flow)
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
     *
     * The record is read under the session's [LockKey.InteractiveFlowSession], held until that commit, so two
     * requests that overlap are serialised: without it each reads the delay as passed and each sends its own mail.
     * It is taken before the gate is inserted, so a request holding the session's row never waits on the key.
     */
    @Transactional
    internal open suspend fun startReset(
        session: OnGoingInteractiveFlowSession,
        login: String?,
        enabledProviders: List<EnabledProvider>
    ): InteractiveFlowSession = lockManager.withLock(listOf(LockKey.InteractiveFlowSession(session.id))) {
        startResetLocked(session, login, enabledProviders)
    }

    private suspend fun startResetLocked(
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
            sessionManager.insertStepsBefore(
                session = session,
                steps = RESET_STEPS,
                beforeStep = establishingStep
            )
        }
        val previous = fetchPasswordResetOrNull(gated)
        if (previous != null && !canResend(gated, previous)) {
            if (previous.login != login) {
                savePasswordReset(gated, login, userId = null, previous.requestedDate)
            }
            return sessionManager.clearReopenedStep(gated, InteractiveFlowStep.PASSWORD_RESET)
        }
        val mail = prepareResetMail(gated, login, enabledProviders)
        savePasswordReset(gated, login, mail.userId)
        sendResetMail(mail)
        return sessionManager.clearReopenedStep(gated, InteractiveFlowStep.PASSWORD_RESET)
    }

    /**
     * Withdraw the reset the end-user asked for in [session], and return the session as it now stands: its steps are
     * taken out, and what it proved and chose is dropped, the account its code signed in included, with the second
     * factor the session went through for that account. Nothing of it is applied when the session completes.
     *
     * The record is kept, holding the identifier typed, the account a code went to and when it was asked for: how
     * soon another code may be asked for still counts from it, as `docs/design/passwords.md` has it, and the same
     * identifier typed again within that wait leads back to the code page. A code that proved the account is not
     * brought back: a code proves an account once.
     */
    suspend fun withdrawReset(session: OnGoingInteractiveFlowSession): OnGoingInteractiveFlowSession {
        val passwordReset = fetchPasswordResetOrNull(session)
        val signedOut = if (provesAccountOf(passwordReset, session)) {
            mfaManager.withdrawSecondFactor(sessionManager.unsetAuthenticatedUserId(session))
        } else {
            session
        }
        val withdrawn = sessionManager.removeSteps(signedOut, RESET_STEPS)
        passwordReset?.let {
            updateRecord(withdrawn, it.copy(codeProvenDate = null, newPassword = null, passwordChosenDate = null))
        }
        return withdrawn
    }

    /**
     * Drop the new password the end-user chose for the reset of [session], so the new password step asks for one
     * again. Writes nothing where the session carries no reset.
     */
    suspend fun dropChosenPassword(session: OnGoingInteractiveFlowSession) {
        val passwordReset = fetchPasswordResetOrNull(session) ?: return
        updateRecord(session, passwordReset.copy(newPassword = null, passwordChosenDate = null))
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
     * Throws the internal `flow.password.reset.disabled` where [flow] offers [session] no reset. Nothing is asked
     * for again where [session] carries no reset, one whose code has proven the account already, or one whose user
     * is established otherwise: the reset is resolved there, and a code would prove nothing.
     *
     * The providers a notice may name are listed before its transaction opens, for the reason [requestCode]
     * gives.
     */
    open suspend fun resendCode(
        session: OnGoingInteractiveFlowSession,
        flow: InteractiveFlow
    ): ResendResult {
        checkOffered(session, flow)
        return restartReset(session, providerManager.listEnabledProviders())
    }

    /**
     * What [resendCode] does once its flow is known to offer a reset, naming in a notice only the providers of
     * [enabledProviders].
     *
     * It is one transaction, and reads the record under the session's lock, for the reasons [startReset] gives.
     */
    @Transactional
    internal open suspend fun restartReset(
        session: OnGoingInteractiveFlowSession,
        enabledProviders: List<EnabledProvider>
    ): ResendResult = lockManager.withLock(listOf(LockKey.InteractiveFlowSession(session.id))) {
        restartResetLocked(session, enabledProviders)
    }

    private suspend fun restartResetLocked(
        session: OnGoingInteractiveFlowSession,
        enabledProviders: List<EnabledProvider>
    ): ResendResult {
        val passwordReset = fetchCarriedPasswordResetOrNull(session)
        if (
            passwordReset == null ||
            passwordReset.codeProvenDate != null ||
            !session.acceptsAnyUser ||
            !canResend(session, passwordReset)
        ) {
            return ResendResult(resent = false, passwordReset = passwordReset)
        }
        val mail = prepareResetMail(session, passwordReset.login, enabledProviders)
        val saved = savePasswordReset(session, passwordReset.login, mail.userId)
        sendResetMail(mail)
        return ResendResult(resent = true, passwordReset = saved)
    }

    /**
     * Return when another code may be asked for the reset [passwordReset] holds, or null where it may be once the
     * code would have expired, `advanced.validation-code.resend-delay` configuring no delay.
     */
    fun getResendDate(passwordReset: InteractiveFlowSessionStepPasswordReset): LocalDateTime? {
        return uncheckedAdvancedConfig.orThrow().validationCode.resendDelay?.let(passwordReset.requestedDate::plus)
    }

    private fun canResend(
        session: OnGoingInteractiveFlowSession,
        passwordReset: InteractiveFlowSessionStepPasswordReset
    ): Boolean {
        val now = LocalDateTime.now()
        val resendDate = getResendDate(passwordReset)
        if (resendDate != null) return !now.isBefore(resendDate)
        val expiration = uncheckedAdvancedConfig.orThrow().validationCode.expiration
        return !now.isBefore(min(session.expirationDate, passwordReset.requestedDate.plus(expiration)))
    }

    /**
     * Whether a code of the reset the end-user asked for in [session] proved the account the session holds.
     */
    suspend fun isAccountProvenByCode(session: OnGoingInteractiveFlowSession): Boolean {
        return provesAccountOf(fetchPasswordResetOrNull(session), session)
    }

    private fun provesAccountOf(
        passwordReset: InteractiveFlowSessionStepPasswordReset?,
        session: OnGoingInteractiveFlowSession
    ): Boolean {
        val provenUserId = passwordReset?.takeIf { it.codeProvenDate != null }?.userId ?: return false
        return provenUserId == session.userId
    }

    /**
     * Return the reset record attached to the [session], or null where the end-user never asked for a reset in
     * it.
     */
    suspend fun fetchPasswordResetOrNull(session: InteractiveFlowSession): InteractiveFlowSessionStepPasswordReset? {
        return passwordResetRepository.findBySessionId(session.id)
            ?.let(passwordResetMapper::toInteractiveFlowSessionStepPasswordReset)
    }

    /**
     * Return the reset record attached to the [session] where the session still carries the reset's steps, or null
     * where the end-user never asked for one in it or withdrew it by going back: a withdrawn reset keeps its record
     * for the wait it holds, and proves nothing.
     */
    suspend fun fetchCarriedPasswordResetOrNull(
        session: InteractiveFlowSession
    ): InteractiveFlowSessionStepPasswordReset? {
        if (InteractiveFlowStep.PASSWORD_RESET !in session.steps) return null
        return fetchPasswordResetOrNull(session)
    }

    /**
     * Record that the end-user asked, in [session], to reset the password of whichever account holds [login],
     * a code having gone to the account identified by [userId] where it is not null, and return the record.
     *
     * [requestedDate] is when the last code or notice was asked for, which the resend delay runs from: now, unless
     * nothing was sent for this request.
     *
     * A reset asked for again replaces the one before it whole, a code it had proven included: the end-user
     * typed another identifier, and what they proved of the first proves nothing of it.
     */
    suspend fun savePasswordReset(
        session: OnGoingInteractiveFlowSession,
        login: String,
        userId: UUID?,
        requestedDate: LocalDateTime = LocalDateTime.now()
    ): InteractiveFlowSessionStepPasswordReset {
        val entity = InteractiveFlowSessionStepPasswordResetEntity(
            sessionId = session.id,
            login = login,
            userId = userId,
            requestedDate = requestedDate
        )
        saveRecord(session, entity)
        return passwordResetMapper.toInteractiveFlowSessionStepPasswordReset(entity)
    }

    /**
     * Record that a code proved the account [passwordReset] names, and return the record.
     */
    suspend fun markCodeProven(
        session: OnGoingInteractiveFlowSession,
        passwordReset: InteractiveFlowSessionStepPasswordReset
    ): InteractiveFlowSessionStepPasswordReset = updateRecord(
        session,
        passwordReset.copy(codeProvenDate = LocalDateTime.now())
    )

    /**
     * Record the [newPassword] the end-user chose for the reset [passwordReset] holds, and return the record. A
     * password chosen again replaces the one before it.
     */
    suspend fun markPasswordChosen(
        session: OnGoingInteractiveFlowSession,
        passwordReset: InteractiveFlowSessionStepPasswordReset,
        newPassword: HashedPassword
    ): InteractiveFlowSessionStepPasswordReset = updateRecord(
        session,
        passwordReset.copy(newPassword = newPassword, passwordChosenDate = LocalDateTime.now())
    )

    private suspend fun updateRecord(
        session: OnGoingInteractiveFlowSession,
        passwordReset: InteractiveFlowSessionStepPasswordReset
    ): InteractiveFlowSessionStepPasswordReset {
        val entity = InteractiveFlowSessionStepPasswordResetEntity(
            sessionId = session.id,
            login = passwordReset.login,
            userId = passwordReset.userId,
            requestedDate = passwordReset.requestedDate,
            codeProvenDate = passwordReset.codeProvenDate,
            salt = passwordReset.newPassword?.salt ?: ByteArray(0),
            hashedPassword = passwordReset.newPassword?.hash ?: ByteArray(0),
            passwordChosenDate = passwordReset.passwordChosenDate
        )
        passwordResetRepository.update(entity)
        return passwordReset
    }

    private suspend fun saveRecord(
        session: OnGoingInteractiveFlowSession,
        entity: InteractiveFlowSessionStepPasswordResetEntity
    ) {
        if (passwordResetRepository.findBySessionId(session.id) != null) {
            passwordResetRepository.update(entity)
        } else {
            passwordResetRepository.save(entity)
        }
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
        val passwordReset: InteractiveFlowSessionStepPasswordReset?
    )

    companion object {
        /**
         * The steps asking for a reset puts in front of the sign-in, in the order they run.
         */
        val RESET_STEPS = listOf(
            InteractiveFlowStep.PASSWORD_RESET,
            InteractiveFlowStep.PASSWORD_RESET_VALIDATION,
            InteractiveFlowStep.PASSWORD_RESET_CHOICE
        )
    }
}
