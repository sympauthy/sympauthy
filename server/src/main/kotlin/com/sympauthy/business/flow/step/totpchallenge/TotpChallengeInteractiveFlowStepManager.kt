package com.sympauthy.business.flow.step.totpchallenge

import com.sympauthy.business.audit.AuditFailure
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowSignInRecorder
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.mfa.TotpManager
import com.sympauthy.business.user.User
import com.sympauthy.exception.toOutcome
import com.sympauthy.platform.telemetry.AuthenticationMetrics
import com.sympauthy.platform.telemetry.AuthenticationMetrics.Companion.SECOND_FACTOR
import com.sympauthy.platform.telemetry.AuthenticationMetrics.Companion.TOTP
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Singleton
class TotpChallengeInteractiveFlowStepManager(
    @Inject private val totpManager: TotpManager,
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val authenticationMetrics: AuthenticationMetrics,
    @Inject private val signInRecorder: InteractiveFlowSignInRecorder
) {

    /**
     * Validates the TOTP [code] submitted by [user] during the MFA step of the authorization flow.
     *
     * Throws a recoverable [com.sympauthy.business.exception.BusinessException] if:
     * - the [code] is null or blank.
     * - the [code] does not match any of the user's confirmed TOTP enrollments.
     *
     * A [code] typed that matches none of them is recorded as a failed sign-in of [session] against [user].
     *
     * On success, records [com.sympauthy.business.flow.OnGoingInteractiveFlowSession.mfaPassedDate]
     * on the session and returns the updated session. Where the end-user answered it from the challenge selection
     * page, the [InteractiveFlowStep.TOTP_CHALLENGE] step is put right after that selection, which it settles.
     */
    suspend fun validateTotpChallenge(
        session: OnGoingInteractiveFlowSession,
        user: User,
        code: String?
    ): InteractiveFlowSession = authenticationMetrics.recordAttempt(TOTP, null, SECOND_FACTOR, Throwable::toOutcome) {
        if (code.isNullOrBlank() || !totpManager.isCodeValidForUser(user, code)) {
            if (!code.isNullOrBlank()) {
                signInRecorder.recordFailedSignIn(session, user.id, AuditFailure.INVALID_CREDENTIALS)
            }
            throw recoverableBusinessExceptionOf(
                detailsId = "flow.mfa.totp.challenge.invalid_code",
                descriptionId = "description.flow.mfa.totp.challenge.invalid_code"
            )
        }
        return@recordAttempt sessionManager.setMfaPassed(
            sessionManager.insertStepIfMissingAfter(
                session,
                InteractiveFlowStep.TOTP_CHALLENGE,
                InteractiveFlowStep.MFA_CHALLENGE
            )
        )
    }
}
