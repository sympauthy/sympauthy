package com.sympauthy.business.flow.step.passkeychallenge

import com.sympauthy.business.audit.AuditAuthFactor
import com.sympauthy.business.audit.AuditFailure
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowSignInRecorder
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.passkey.InteractiveFlowSessionPasskeyManager
import com.sympauthy.business.flow.passkey.PasskeyRequestOptions
import com.sympauthy.business.mfa.PasskeyAssertion
import com.sympauthy.business.mfa.PasskeyManager
import com.sympauthy.business.user.User
import com.sympauthy.exception.toOutcome
import com.sympauthy.platform.telemetry.AuthenticationMetrics
import com.sympauthy.platform.telemetry.AuthenticationMetrics.Companion.PASSKEY
import com.sympauthy.platform.telemetry.AuthenticationMetrics.Companion.SECOND_FACTOR
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * Manager of the passkey challenge step: what its page hands the browser to ask for one of the account's passkeys, and
 * the passkey the browser answers with.
 */
@Singleton
class PasskeyChallengeInteractiveFlowStepManager(
    @Inject private val sessionPasskeyManager: InteractiveFlowSessionPasskeyManager,
    @Inject private val passkeyManager: PasskeyManager,
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val authenticationMetrics: AuthenticationMetrics,
    @Inject private val signInRecorder: InteractiveFlowSignInRecorder
) {

    /**
     * What the challenge page hands the browser for it to ask for one of the passkeys of [user] in [session], and of
     * no other account.
     *
     * Throws the recoverable `flow.passkey.disabled` while passkeys are not enabled.
     */
    suspend fun getRequestOptions(session: OnGoingInteractiveFlowSession, user: User): PasskeyRequestOptions {
        sessionPasskeyManager.checkEnabled()
        return sessionPasskeyManager.getRequestOptions(session, passkeyManager.findByUserId(user.id))
    }

    /**
     * Verify that one of the passkeys of [user] signed [assertion] in [session], and return the session as it now
     * stands, its second factor passed. Where the end-user answered it from the challenge selection page, the
     * [InteractiveFlowStep.PASSKEY_CHALLENGE] step is put right after that selection, which it settles.
     *
     * Throws the recoverable `flow.passkey.disabled` while passkeys are not enabled, recording nothing, and the
     * recoverable `flow.passkey.challenge.invalid` where the passkey is not one the server holds, is one of another
     * account, or did not sign [assertion] as [InteractiveFlowSessionPasskeyManager.verifyAssertion] verifies it. A
     * passkey the server holds that is refused is recorded as a failed sign-in of [session] against [user].
     */
    suspend fun validatePasskeyChallenge(
        session: OnGoingInteractiveFlowSession,
        user: User,
        assertion: PasskeyAssertion
    ): InteractiveFlowSession {
        sessionPasskeyManager.checkEnabled()
        return authenticationMetrics.recordAttempt(PASSKEY, null, SECOND_FACTOR, Throwable::toOutcome) {
            val passkey = passkeyManager.findByCredentialIdOrNull(assertion.credentialId) ?: throw invalidPasskey()
            if (passkey.userId != user.id || !sessionPasskeyManager.verifyAssertion(session, passkey, assertion)) {
                signInRecorder.recordFailedSignIn(
                    session = session,
                    userId = user.id,
                    failure = AuditFailure.INVALID_CREDENTIALS,
                    authFactor = AuditAuthFactor.WEBAUTHN
                )
                throw invalidPasskey()
            }
            sessionManager.setMfaPassed(
                sessionManager.insertStepIfMissingAfter(
                    session,
                    InteractiveFlowStep.PASSKEY_CHALLENGE,
                    InteractiveFlowStep.MFA_CHALLENGE
                )
            )
        }
    }

    private fun invalidPasskey() = recoverableBusinessExceptionOf(
        detailsId = "flow.passkey.challenge.invalid",
        descriptionId = "description.flow.passkey.challenge.invalid"
    )
}
