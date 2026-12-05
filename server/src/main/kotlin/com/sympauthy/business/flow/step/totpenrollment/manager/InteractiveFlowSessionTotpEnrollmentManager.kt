package com.sympauthy.business.flow.step.totpenrollment.manager

import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.claim.manager.CollectedClaimManager
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.mfa.manager.TotpManager
import com.sympauthy.business.mfa.model.TotpEnrollment
import com.sympauthy.business.user.model.User
import com.sympauthy.config.model.AuthConfig
import com.sympauthy.config.model.orThrow
import com.sympauthy.exception.toOutcome
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics.Companion.ENROLLMENT
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics.Companion.TOTP
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.net.URI

@Singleton
class InteractiveFlowSessionTotpEnrollmentManager(
    @Inject private val totpManager: TotpManager,
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val claimManager: ClaimManager,
    @Inject private val collectedClaimManager: CollectedClaimManager,
    @Inject private val uncheckedAuthConfig: AuthConfig,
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
        val issuer = getIssuer()
        val account = getAccount(user)
        return EnrollmentData(
            enrollment = enrollment,
            uri = totpManager.buildOtpauthUri(issuer, account, enrollment.secret),
            secret = totpManager.encodeSecretToBase32(enrollment.secret)
        )
    }

    /**
     * Confirms the pending TOTP enrollment for [user] by validating the [code] from their authenticator app.
     *
     * On success, also marks the MFA step as passed on the [session]: enrollment confirmation
     * already proves the end-user controls the authenticator app, so a separate challenge is not needed. Where the
     * end-user confirmed it from the enrollment selection page, the [InteractiveFlowStep.TOTP_ENROLLMENT] step is put
     * right after that selection, which it settles.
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

            return@recordAttempt sessionManager.setMfaPassed(
                sessionManager.insertStepIfMissingAfter(
                    session,
                    InteractiveFlowStep.TOTP_ENROLLMENT,
                    InteractiveFlowStep.MFA_ENROLLMENT
                )
            )
        }

    /**
     * Derives the TOTP issuer label from the configured auth issuer URL (e.g. "auth.example.com").
     */
    private fun getIssuer(): String {
        val issuerUrl = uncheckedAuthConfig.orThrow().issuer
        return try {
            URI(issuerUrl).host ?: issuerUrl
        } catch (_: Exception) {
            issuerUrl
        }
    }

    /**
     * Returns the TOTP account label for [user]: the first collected value among the configured
     * identifier claims (in configured priority order), falling back to the user ID when none are available.
     */
    private suspend fun getAccount(user: User): String {
        val collectedClaims = collectedClaimManager.findIdentifierByUserId(user.id)
        return claimManager.listIdentifierClaims()
            .firstNotNullOfOrNull { claim ->
                collectedClaims.firstOrNull { it.claim.id == claim.id }?.value
            }
            ?.toString()
            ?: user.id.toString()
    }
}
