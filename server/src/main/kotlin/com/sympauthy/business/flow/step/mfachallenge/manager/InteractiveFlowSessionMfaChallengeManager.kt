package com.sympauthy.business.flow.step.mfachallenge.manager

import com.sympauthy.business.flow.mfa.model.AvailableMfaMethod
import com.sympauthy.business.flow.mfa.model.MfaAutoRedirect
import com.sympauthy.business.flow.mfa.model.MfaMethodSelection
import com.sympauthy.business.flow.mfa.model.MfaRoutingResult
import com.sympauthy.business.flow.step.mfaenrollment.manager.InteractiveFlowSessionMfaEnrollmentManager
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.mfa.manager.TotpManager
import com.sympauthy.business.mfa.model.MfaMethodType
import com.sympauthy.business.user.model.User
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * Manager owning the MFA **challenge** step. It routes the challenge method-selection step: auto-redirect
 * to the challenge when a single method is enrolled, or offer a choice when several methods are enrolled.
 *
 * The enrollment step is owned by [InteractiveFlowSessionMfaEnrollmentManager]; the two are kept isolated.
 */
@Singleton
class InteractiveFlowSessionMfaChallengeManager(
    @Inject private val totpManager: TotpManager
) {

    /**
     * Return the [MfaRoutingResult] for the challenge method-selection step of the [user].
     *
     * Auto-redirects to the challenge when a single method is enrolled; offers a choice (no skip) when the
     * user has enrolled several methods.
     */
    suspend fun getChallengeRoutingResult(
        user: User
    ): MfaRoutingResult {
        val enrollments = totpManager.findConfirmedEnrollments(user.id)
        return if (enrollments.size > 1) {
            MfaMethodSelection(
                methods = listOf(
                    AvailableMfaMethod(type = MfaMethodType.TOTP, page = InteractiveFlowStepPage.MfaTotpChallenge)
                ),
                skippable = false
            )
        } else {
            MfaAutoRedirect(InteractiveFlowStepPage.MfaTotpChallenge)
        }
    }
}
