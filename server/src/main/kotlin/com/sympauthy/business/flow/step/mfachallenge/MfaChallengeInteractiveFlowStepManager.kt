package com.sympauthy.business.flow.step.mfachallenge

import com.sympauthy.business.flow.mfa.AvailableMfaMethod
import com.sympauthy.business.flow.mfa.InteractiveFlowSessionMfaManager
import com.sympauthy.business.flow.mfa.MfaAutoRedirect
import com.sympauthy.business.flow.mfa.MfaMethodSelection
import com.sympauthy.business.flow.mfa.MfaRoutingResult
import com.sympauthy.business.flow.mfa.challengePage
import com.sympauthy.business.flow.step.mfaenrollment.MfaEnrollmentInteractiveFlowStepManager
import com.sympauthy.business.mfa.MfaMethodType
import com.sympauthy.business.user.User
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.UUID

/**
 * Manager owning the MFA **challenge** step. It routes the challenge method-selection step: auto-redirect
 * to the challenge when a single method is enrolled, or offer a choice when several methods are enrolled.
 *
 * The enrollment step is owned by [MfaEnrollmentInteractiveFlowStepManager]; the two are kept isolated.
 */
@Singleton
class MfaChallengeInteractiveFlowStepManager(
    @Inject private val mfaManager: InteractiveFlowSessionMfaManager
) {

    /**
     * Return the [MfaRoutingResult] for the challenge method-selection step of the [user].
     *
     * Auto-redirects to the challenge when a single method is enrolled; offers a choice (no skip) otherwise.
     */
    suspend fun getChallengeRoutingResult(
        user: User
    ): MfaRoutingResult {
        val methods = getChallengeableMethodTypes(user.id)
        val onlyMethod = methods.singleOrNull()
        return if (onlyMethod != null) {
            MfaAutoRedirect(onlyMethod.challengePage)
        } else {
            MfaMethodSelection(
                methods = methods.map { AvailableMfaMethod(type = it, page = it.challengePage) },
                skippable = false
            )
        }
    }

    /**
     * The methods the account [userId] may answer a challenge with: those it holds among the methods enabled.
     */
    suspend fun getChallengeableMethodTypes(userId: UUID): List<MfaMethodType> =
        mfaManager.findEnrolledMethodTypes(userId)

    /**
     * Whether the account [userId] is offered a choice of methods to answer a challenge with: it does not hold exactly
     * one method among those enabled.
     */
    suspend fun isChoiceOffered(userId: UUID): Boolean = getChallengeableMethodTypes(userId).size != 1
}
