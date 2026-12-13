package com.sympauthy.business.flow.step.mfachallenge

import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.mfa.AvailableMfaMethod
import com.sympauthy.business.flow.mfa.InteractiveFlowSessionMfaManager
import com.sympauthy.business.flow.mfa.MfaAutoRedirect
import com.sympauthy.business.flow.mfa.MfaMethodSelection
import com.sympauthy.business.flow.mfa.MfaRoutingResult
import com.sympauthy.business.flow.mfa.canUse
import com.sympauthy.business.flow.mfa.challengePage
import com.sympauthy.business.flow.mfa.mfaNoMethodForBrowserExceptionOf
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
     * Return the [MfaRoutingResult] for the challenge method-selection step of the [user] of [session].
     *
     * Auto-redirects to the challenge when a single method can be answered with; offers a choice (no skip) otherwise.
     *
     * Throws the non-recoverable `flow.mfa.no_method_for_browser` where the account holds methods and none of them
     * can be used in the browser of [session]: a choice with nothing to pick would leave the end-user standing on it.
     */
    suspend fun getChallengeRoutingResult(
        session: InteractiveFlowSession,
        user: User
    ): MfaRoutingResult {
        val methods = getChallengeableMethodTypes(session, user.id)
        if (methods.isEmpty() && mfaManager.findEnrolledMethodTypes(user.id).isNotEmpty()) {
            throw mfaNoMethodForBrowserExceptionOf()
        }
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
     * The methods the account [userId] may answer a challenge with in [session]: those it holds among the methods
     * enabled, that the browser of [session] can use.
     */
    suspend fun getChallengeableMethodTypes(session: InteractiveFlowSession, userId: UUID): List<MfaMethodType> =
        mfaManager.findEnrolledMethodTypes(userId).filter(session::canUse)

    /**
     * Whether the account [userId] is offered a choice of methods to answer a challenge with in [session]: it does not
     * hold exactly one method it may answer with there.
     */
    suspend fun isChoiceOffered(session: InteractiveFlowSession, userId: UUID): Boolean =
        getChallengeableMethodTypes(session, userId).size != 1
}
