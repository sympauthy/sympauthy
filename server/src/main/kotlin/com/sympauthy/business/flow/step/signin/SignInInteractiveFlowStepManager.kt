package com.sympauthy.business.flow.step.signin

import com.sympauthy.business.audit.AuditFailure
import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.InteractiveFlowCredentialDispatcher
import com.sympauthy.business.flow.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowSignInRecorder
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.VerifiedCredential
import com.sympauthy.business.flow.recordAttemptOfDeclaredKind
import com.sympauthy.business.flow.step.reauthentication.ReauthenticationInteractiveFlowStepManager
import com.sympauthy.business.password.PasswordManager
import com.sympauthy.business.securitycontext.ObservedRequest
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserManager
import com.sympauthy.business.user.UserStatus
import com.sympauthy.config.auth.AuthConfig
import com.sympauthy.config.auth.EnabledAuthConfig
import com.sympauthy.config.auth.orThrow
import com.sympauthy.platform.telemetry.AuthenticationMetrics
import com.sympauthy.platform.telemetry.AuthenticationMetrics.Companion.PASSWORD
import com.sympauthy.platform.telemetry.AuthenticationMetrics.Companion.SIGN_IN
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * Manager of the sign-in step's password: an end-user signing in with a login and a password, applied to the session
 * as [InteractiveFlowCredentialDispatcher] picks.
 */
@Singleton
class SignInInteractiveFlowStepManager(
    @Inject private val collectedClaimManager: CollectedClaimManager,
    @Inject private val passwordManager: PasswordManager,
    @Inject private val credentialDispatcher: InteractiveFlowCredentialDispatcher,
    @Inject private val userManager: UserManager,
    @Inject private val uncheckedAuthConfig: AuthConfig,
    @Inject private val authenticationMetrics: AuthenticationMetrics,
    @Inject private val signInRecorder: InteractiveFlowSignInRecorder,
    @Inject private val reauthenticationManager: ReauthenticationInteractiveFlowStepManager
) {

    /**
     * True if the sign-in by login/password is enabled. False otherwise.
     */
    val signInEnabled: Boolean
        get() = uncheckedAuthConfig.orThrow().passwordEnabled

    /**
     * Find the committed end-user holding [identifierClaimValue] under any one of the claims
     * [EnabledAuthConfig.identifierClaims] configures. Otherwise, return null.
     *
     * The rows are matched on the spelling they are compared in rather than the one they publish, so an
     * account is reached however the person who owns it capitalised their own value. A claim that could
     * hold no such value at all is not offered one, and matches nothing — no row of it holds a value that
     * claim would have refused.
     */
    internal suspend fun findByAnyIdentifierClaimValue(identifierClaimValue: String): User? {
        val folded = collectedClaimManager.getIdentifierFoldedValuesOf(identifierClaimValue)
        return userManager.findByAnyIdentifierClaimValue(folded)
    }

    /**
     * Verify the [login] and [password] the end-user of [session] signed in with, then apply them to [session] as
     * the step [current] and the session pick, and return the session as it now stands.
     *
     * What applying them does — sign in, prove the account a re-authentication names, or nothing — is
     * [InteractiveFlowCredentialDispatcher.apply]'s. [observedRequest] names the place this request came from,
     * which the controller helper has already recorded against the session; it is marked as one a credential was
     * proven at only where applying the password establishes or proves **this session's** user. The password is
     * verified against whatever account matches [login], which is not necessarily the session's, so marking it any
     * earlier would let anybody holding the session's state write their own address into somebody else's history.
     *
     * Recorded as a sign-in attempt, a re-authentication included since it proves a credential, unless no step
     * applies it: that authenticates nobody, and is not an attempt.
     */
    suspend fun signInWithPassword(
        session: OnGoingInteractiveFlowSession,
        current: InteractiveFlowCurrentStep?,
        login: String?,
        password: String?,
        observedRequest: ObservedRequest
    ): InteractiveFlowSession =
        authenticationMetrics.recordAttemptOfDeclaredKind(PASSWORD, null, SIGN_IN) { declareKind ->
            val credential = verifyPassword(session, current, login, password)
            credentialDispatcher.apply(session, current, credential, observedRequest, declareKind)
        }

    /**
     * Return the enabled account [login] identifies and the one of its passwords [password] matches.
     *
     * An account [login] identifies that is not enabled, or whose passwords [password] matches none of, is recorded
     * as a failed sign-in of [session] against it, named by [login] as typed, or against the account the
     * re-authentication gate [current] stands at names, which the password was typed to prove. A [login] no account
     * holds names nobody, and records nothing.
     *
     * Throws the recoverable `flow.password.sign_in.invalid` where either is absent, where no enabled account holds
     * [login], and where [password] matches none of its passwords alike, and the internal
     * `flow.password.sign_in.disabled` while [signInEnabled] is false. Nothing is bound on any session.
     */
    private suspend fun verifyPassword(
        session: OnGoingInteractiveFlowSession,
        current: InteractiveFlowCurrentStep?,
        login: String?,
        password: String?
    ): VerifiedCredential.Password {
        if (!signInEnabled) {
            throw internalBusinessExceptionOf("flow.password.sign_in.disabled")
        }
        if (login.isNullOrBlank() || password.isNullOrBlank()) {
            throw recoverableBusinessExceptionOf(
                detailsId = "flow.password.sign_in.invalid",
                descriptionId = "description.flow.password.sign_in.invalid"
            )
        }

        val user = findByAnyIdentifierClaimValue(login)
        // The user does not exist or has been created using a third-party provider.
        if (user == null || user.status != UserStatus.ENABLED) {
            user?.let { recordFailedSignIn(session, current, it, AuditFailure.ACCOUNT_DISABLED, login) }
            throw recoverableBusinessExceptionOf(
                detailsId = "flow.password.sign_in.invalid",
                descriptionId = "description.flow.password.sign_in.invalid"
            )
        }

        val passwordId = passwordManager.findMatchingPasswordIdOrNull(user, password)
        if (passwordId == null) {
            recordFailedSignIn(session, current, user, AuditFailure.INVALID_CREDENTIALS, login)
            throw recoverableBusinessExceptionOf(
                detailsId = "flow.password.sign_in.invalid",
                descriptionId = "description.flow.password.sign_in.invalid"
            )
        }
        return VerifiedCredential.Password(user = user, passwordId = passwordId)
    }

    /**
     * Record that [session] failed to sign into [user], whom [login] identifies, for [failure], named by [login] as
     * typed.
     *
     * Where [current] is the re-authentication gate and [user] is not the account it names, the failure is that
     * account's instead, as one of invalid credentials: [login] was not its identifier, whatever became of [user].
     */
    private suspend fun recordFailedSignIn(
        session: OnGoingInteractiveFlowSession,
        current: InteractiveFlowCurrentStep?,
        user: User,
        failure: AuditFailure,
        login: String
    ) {
        if (current?.step != InteractiveFlowStep.REAUTHENTICATION) {
            signInRecorder.recordFailedSignIn(session, user.id, failure, login)
            return
        }
        val reauthenticatedUserId = reauthenticationManager.fetchReauthenticationOrNull(session)?.userId ?: return
        if (reauthenticatedUserId == user.id) {
            signInRecorder.recordFailedSignIn(session, user.id, failure, login)
        } else {
            signInRecorder.recordFailedSignIn(session, reauthenticatedUserId, AuditFailure.INVALID_CREDENTIALS)
        }
    }
}
