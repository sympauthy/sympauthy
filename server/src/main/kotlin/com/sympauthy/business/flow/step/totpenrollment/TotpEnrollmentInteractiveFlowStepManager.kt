package com.sympauthy.business.flow.step.totpenrollment

import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.mfa.MfaAccountLabelResolver
import com.sympauthy.business.mfa.TotpEnrollment
import com.sympauthy.business.mfa.TotpManager
import com.sympauthy.business.user.User
import com.sympauthy.exception.toOutcome
import com.sympauthy.platform.telemetry.AuthenticationMetrics
import com.sympauthy.platform.telemetry.AuthenticationMetrics.Companion.ENROLLMENT
import com.sympauthy.platform.telemetry.AuthenticationMetrics.Companion.TOTP
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Singleton
class TotpEnrollmentInteractiveFlowStepManager(
    @Inject private val totpManager: TotpManager,
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val labelResolver: MfaAccountLabelResolver,
    @Inject private val authenticationMetrics: AuthenticationMetrics
) {

    data class EnrollmentData(
        val enrollment: TotpEnrollment,
        val uri: String,
        val secret: String
    )

    /**
     * Returns the data needed to display the enrollment screen for the TOTP enrollment of the [user] waiting to be
     * confirmed in the [session]: an otpauth:// URI for QR code generation and the raw base32 secret for manual
     * entry.
     *
     * An enrollment is initiated when the session has none waiting for confirmation; otherwise the same one is
     * returned on every call, until it is confirmed.
     */
    suspend fun getEnrollmentData(session: OnGoingInteractiveFlowSession, user: User): EnrollmentData {
        val enrollment = totpManager.getOrInitiatePendingEnrollment(user, session)
        val issuer = labelResolver.resolveIssuer()
        val account = labelResolver.resolveAccount(user)
        return EnrollmentData(
            enrollment = enrollment,
            uri = totpManager.buildOtpauthUri(issuer, account, enrollment.secret),
            secret = totpManager.encodeSecretToBase32(enrollment.secret)
        )
    }

    /**
     * Confirms the pending TOTP enrollment for [user] by validating the [code] from their authenticator app.
     *
     * On success, also marks the MFA step as passed on the [session], where it has not passed it already: enrollment
     * confirmation already proves the end-user controls the authenticator app, so a separate challenge is not
     * needed. Where the end-user confirmed it from the enrollment selection page, the
     * [InteractiveFlowStep.TOTP_ENROLLMENT] step is put right after that selection, which it settles.
     *
     * Throws a recoverable [com.sympauthy.business.exception.BusinessException] if:
     * - no enrollment is waiting for confirmation in the [session].
     * - the [code] is missing or invalid.
     */
    suspend fun confirmEnrollment(
        session: OnGoingInteractiveFlowSession,
        user: User,
        code: String?
    ): OnGoingInteractiveFlowSession =
        authenticationMetrics.recordAttempt(TOTP, null, ENROLLMENT, Throwable::toOutcome) {
            val pendingEnrollment = totpManager.findPendingEnrollmentOrNull(user, session)
                ?: throw recoverableBusinessExceptionOf(
                    detailsId = "flow.mfa.totp.enroll.no_pending_enrollment",
                    descriptionId = "description.flow.mfa.totp.enroll.no_pending_enrollment"
                )

            if (code.isNullOrBlank() || totpManager.confirmEnrollment(pendingEnrollment, code) == null) {
                throw recoverableBusinessExceptionOf(
                    detailsId = "flow.mfa.totp.enroll.invalid_code",
                    descriptionId = "description.flow.mfa.totp.enroll.invalid_code"
                )
            }

            val enrolled = sessionManager.insertStepIfMissingAfter(
                session,
                InteractiveFlowStep.TOTP_ENROLLMENT,
                InteractiveFlowStep.MFA_ENROLLMENT
            )
            // A second method enrolled from the second choice leaves the moment the first passed the second factor.
            return@recordAttempt if (enrolled.mfaPassed) enrolled else sessionManager.setMfaPassed(enrolled)
        }
}
