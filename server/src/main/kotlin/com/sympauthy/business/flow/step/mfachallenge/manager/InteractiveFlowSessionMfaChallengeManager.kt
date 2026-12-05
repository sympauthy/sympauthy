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
import java.util.UUID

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
        return if (isChoiceOffered(user.id)) {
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

    /**
     * Whether the account [userId] is offered a choice of methods to answer a challenge with: it has enrolled more
     * than one.
     */
    suspend fun isChoiceOffered(userId: UUID): Boolean {
        return totpManager.findConfirmedEnrollments(userId).size > 1
    }
}
