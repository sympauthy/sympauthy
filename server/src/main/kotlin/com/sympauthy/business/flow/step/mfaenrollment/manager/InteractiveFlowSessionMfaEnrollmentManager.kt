package com.sympauthy.business.flow.step.mfaenrollment.manager

import com.sympauthy.business.flow.mfa.model.AvailableMfaMethod
import com.sympauthy.business.flow.mfa.model.MfaAutoRedirect
import com.sympauthy.business.flow.mfa.model.MfaMethodSelection
import com.sympauthy.business.flow.mfa.model.MfaRoutingResult
import com.sympauthy.business.flow.step.mfachallenge.manager.InteractiveFlowSessionMfaChallengeManager
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.InteractiveFlowType
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.mfa.manager.TotpManager
import com.sympauthy.business.mfa.model.MfaMethodType
import com.sympauthy.config.model.MfaConfig
import com.sympauthy.config.model.orThrow
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.net.URI

/**
 * Manager of the MFA enrollment selection step: which methods the selection page offers to enroll, and skipping an
 * enrollment that is optional. Enrolling the method picked is its own step's.
 *
 * The challenge selection step is owned by
 * [com.sympauthy.business.flow.step.mfachallenge.manager.InteractiveFlowSessionMfaChallengeManager]; the two are kept
 * isolated.
 */
@Singleton
class InteractiveFlowSessionMfaEnrollmentManager(
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val uncheckedMfaConfig: MfaConfig,
    @Inject private val totpManager: TotpManager,
) {

    /**
     * Return the [MfaRoutingResult] for the enrollment method-selection step of [session].
     *
     * TOTP is the only enrollable method today. When the enrollment can be skipped (see
     * [isEnrollmentSkippable]) the method is offered with a skip option; otherwise the end-user is
     * auto-redirected straight to the TOTP enrollment (there is no real choice to make).
     */
    suspend fun getEnrollmentRoutingResult(
        session: OnGoingInteractiveFlowSession
    ): MfaRoutingResult {
        return if (isEnrollmentSkippable(session)) {
            MfaMethodSelection(
                methods = listOf(
                    AvailableMfaMethod(type = MfaMethodType.TOTP, page = InteractiveFlowStepPage.MfaTotpEnroll)
                ),
                skippable = true
            )
        } else {
            MfaAutoRedirect(InteractiveFlowStepPage.MfaTotpEnroll)
        }
    }

    /**
     * Whether the end-user may skip the MFA enrollment of [session].
     *
     * Skippable only when MFA is optional (`mfa.required=false`) and the enrollment is not standalone (the
     * session runs the [InteractiveFlowType.MFA_ENROLLMENT] flow) — a client that explicitly
     * requested an enrollment must not have it skipped. The user is, by construction of the enrollment
     * step, not yet enrolled.
     */
    suspend fun isEnrollmentSkippable(session: OnGoingInteractiveFlowSession): Boolean {
        if (uncheckedMfaConfig.orThrow().required) return false
        return session.flowType != InteractiveFlowType.MFA_ENROLLMENT
    }

    /**
     * Marks the MFA enrollment step as passed without the end-user enrolling a method.
     *
     * Throws an unrecoverable [com.sympauthy.business.exception.BusinessException] if:
     * - MFA is required (`mfa.required=true`),
     * - the enrollment is a standalone, client-initiated one, or
     * - the end-user has already enrolled in at least one MFA method.
     */
    suspend fun skipMfa(session: OnGoingInteractiveFlowSession): OnGoingInteractiveFlowSession {
        if (uncheckedMfaConfig.orThrow().required) {
            throw internalBusinessExceptionOf("flow.mfa.skip.not_allowed")
        }
        if (session.flowType == InteractiveFlowType.MFA_ENROLLMENT) {
            throw internalBusinessExceptionOf("flow.mfa.skip.not_allowed_standalone")
        }
        val userId = session.userId
            ?: throw internalBusinessExceptionOf("flow.mfa.skip.not_allowed")
        if (totpManager.findConfirmedEnrollments(userId).isNotEmpty()) {
            throw internalBusinessExceptionOf("flow.mfa.skip.not_allowed_when_enrolled")
        }
        return sessionManager.setMfaPassed(session)
    }

}
