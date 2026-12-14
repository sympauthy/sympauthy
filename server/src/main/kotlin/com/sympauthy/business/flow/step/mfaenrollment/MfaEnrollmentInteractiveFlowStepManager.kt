package com.sympauthy.business.flow.step.mfaenrollment

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.CONCURRENT_MODIFICATION_DETAILS_ID
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowType
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.mfa.AvailableMfaMethod
import com.sympauthy.business.flow.mfa.ENROLLMENT_STEPS
import com.sympauthy.business.flow.mfa.InteractiveFlowSessionMfaManager
import com.sympauthy.business.flow.mfa.MfaAutoRedirect
import com.sympauthy.business.flow.mfa.MfaMethodSelection
import com.sympauthy.business.flow.mfa.MfaPassOver
import com.sympauthy.business.flow.mfa.MfaRoutingResult
import com.sympauthy.business.flow.mfa.canUse
import com.sympauthy.business.flow.mfa.enrollmentPage
import com.sympauthy.business.flow.mfa.enrollmentStep
import com.sympauthy.business.flow.mfa.mfaNoMethodForBrowserExceptionOf
import com.sympauthy.business.flow.step.mfachallenge.MfaChallengeInteractiveFlowStepManager
import com.sympauthy.business.mfa.MfaMethodType
import com.sympauthy.config.mfa.MfaConfig
import com.sympauthy.config.mfa.orThrow
import com.sympauthy.data.flow.step.mfaenrollment.InteractiveFlowSessionStepMfaEnrollmentEntity
import com.sympauthy.data.flow.step.mfaenrollment.InteractiveFlowSessionStepMfaEnrollmentRepository
import com.sympauthy.platform.isRowAlreadyThere
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.time.LocalDateTime

/**
 * Manager of the MFA enrollment selection step: which methods the selection page offers to enroll, skipping an
 * enrollment that is optional, and the second choice offered once a method is enrolled. Enrolling the method picked is
 * its own step's.
 *
 * **The second choice** is the selection page shown again once the end-user enrolled one method, offering the other
 * enabled methods and a skip, which is accepted whatever `mfa.required` says since the account then holds a second
 * factor.
 *
 * **What this step records**, on its own record: when the end-user skipped the second choice, and when the first was
 * passed over because the browser could use none of the methods it offered.
 *
 * The challenge selection step is owned by [MfaChallengeInteractiveFlowStepManager]; the two are kept isolated.
 */
@Singleton
class MfaEnrollmentInteractiveFlowStepManager(
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val mfaManager: InteractiveFlowSessionMfaManager,
    @Inject private val uncheckedMfaConfig: MfaConfig,
    @Inject private val enrollmentRepository: InteractiveFlowSessionStepMfaEnrollmentRepository,
) {

    /**
     * Return the [MfaRoutingResult] for the enrollment method-selection step of [session], as
     * [getEnrollmentRoutingResult] does, having passed the choice over where it is [MfaPassOver]: the second choice is
     * recorded as skipped, and the first as passed over, the MFA enrollment step then passed.
     *
     * A concurrent request passing the same first choice over first is taken as the pass-over it is, rather than as a
     * conflict failing the session: loading the selection page twice is no action of the end-user.
     */
    suspend fun routeEnrollment(session: OnGoingInteractiveFlowSession): MfaRoutingResult {
        val result = getEnrollmentRoutingResult(session)
        if (result == MfaPassOver) passOver(session)
        return result
    }

    /**
     * Return the [MfaRoutingResult] for the enrollment method-selection step of [session].
     *
     * On the second choice, the methods left to enroll are offered with a skip. Otherwise every method [session] may
     * enroll is offered, with a skip where the enrollment is optional (see [isEnrollmentSkippable]); where there is
     * one method and no skip, the end-user is auto-redirected straight to its enrollment, there being no real choice
     * to make.
     *
     * Where no method offered can be used in the browser of [session], a choice the end-user may skip is
     * [MfaPassOver], passed over as a skip of it would be, and one they may not skip throws the non-recoverable
     * `flow.mfa.no_method_for_browser`: a skip in its place would get around `mfa.required`.
     */
    suspend fun getEnrollmentRoutingResult(session: OnGoingInteractiveFlowSession): MfaRoutingResult {
        if (isOnSecondChoice(session)) {
            val methods = getMethodsLeftToEnroll(session).filter(session::canUse)
            if (methods.isEmpty()) return MfaPassOver
            return MfaMethodSelection(methods = methods.map(::toAvailableMethod), skippable = true)
        }
        val methods = getEnrollableMethodTypes(session)
        val skippable = isEnrollmentSkippable(session)
        if (isNothingUsableOffered(session)) {
            if (skippable) return MfaPassOver
            throw mfaNoMethodForBrowserExceptionOf()
        }
        val onlyMethod = methods.singleOrNull()
        return if (onlyMethod != null && !skippable) {
            MfaAutoRedirect(onlyMethod.enrollmentPage)
        } else {
            MfaMethodSelection(methods = methods.map(::toAvailableMethod), skippable = skippable)
        }
    }

    /**
     * The methods [session] may enroll, in the order the selection page lists them: those [session] offers (see
     * [getOfferedMethodTypes]) that its browser can use.
     */
    fun getEnrollableMethodTypes(session: InteractiveFlowSession): List<MfaMethodType> {
        return getOfferedMethodTypes(session).filter(session::canUse)
    }

    /**
     * Whether the first choice of a method to enroll in [session] offers methods, none of which its browser can use:
     * they are all passkeys, and the pages said their browser cannot use one. The choice is then passed over where the
     * end-user may skip it, and fails the session where they may not.
     */
    fun isNothingUsableOffered(session: InteractiveFlowSession): Boolean {
        return getEnrollableMethodTypes(session).isEmpty() && getOfferedMethodTypes(session).isNotEmpty()
    }

    /**
     * The methods [session] offers to enroll, whatever its browser can use: every method enabled, but a passkey where
     * a client or an administrator started the enrollment. That enrollment proves nothing about who drives the
     * browser, and a passkey would be a sign-in credential handed to it.
     */
    private fun getOfferedMethodTypes(session: InteractiveFlowSession): List<MfaMethodType> {
        val enabled = mfaManager.getEnabledMethodTypes()
        return if (session.flowType == InteractiveFlowType.MFA_ENROLLMENT) {
            enabled - MfaMethodType.PASSKEY
        } else {
            enabled
        }
    }

    /**
     * Whether the end-user of [session], which has not enrolled a method yet, picks one on the selection page rather
     * than being sent straight to the one method to enroll: the enrollment may be skipped, or there is not exactly one
     * method to pick.
     */
    suspend fun isSelectionPresented(session: OnGoingInteractiveFlowSession): Boolean {
        return isEnrollmentSkippable(session) || getEnrollableMethodTypes(session).size != 1
    }

    /**
     * Whether [session] stands on the second choice: it enrolled one method, which passed its second factor, another
     * method is left to enroll, and the end-user has not skipped it.
     */
    suspend fun isOnSecondChoice(session: OnGoingInteractiveFlowSession): Boolean {
        if (!session.mfaPassed) return false
        if (session.steps.count { it in ENROLLMENT_STEPS } != 1) return false
        // Answered from the configuration first, so a session with no other method to offer reads nothing.
        if (getOfferedMethodTypes(session).all { it.enrollmentStep in session.steps }) return false
        if (fetchSecondChoiceSkippedDateOrNull(session) != null) return false
        return getMethodsLeftToEnroll(session).isNotEmpty()
    }

    /**
     * Whether the end-user may skip the first choice of a method to enroll in [session].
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
     * Skip the choice [session] stands on: the second choice, which is recorded as skipped, or the first, which marks
     * the MFA enrollment step as passed without the end-user enrolling a method.
     *
     * Throws an unrecoverable [com.sympauthy.business.exception.BusinessException] where the first choice is skipped
     * and:
     * - MFA is required (`mfa.required=true`),
     * - the enrollment is a standalone, client-initiated one, or
     * - the end-user has already enrolled in at least one MFA method.
     */
    suspend fun skipMfa(session: OnGoingInteractiveFlowSession): OnGoingInteractiveFlowSession {
        if (isOnSecondChoice(session)) {
            recordSecondChoiceSkipped(session)
            return session
        }
        if (uncheckedMfaConfig.orThrow().required) {
            throw internalBusinessExceptionOf("flow.mfa.skip.not_allowed")
        }
        if (session.flowType == InteractiveFlowType.MFA_ENROLLMENT) {
            throw internalBusinessExceptionOf("flow.mfa.skip.not_allowed_standalone")
        }
        val userId = session.userId
            ?: throw internalBusinessExceptionOf("flow.mfa.skip.not_allowed")
        if (mfaManager.findEnrolledMethodTypes(userId).isNotEmpty()) {
            throw internalBusinessExceptionOf("flow.mfa.skip.not_allowed_when_enrolled")
        }
        // A pass-over recorded before a back past the sign-in is no longer what settled this choice.
        enrollmentRepository.updateFirstChoicePassedOverDate(session.id, null)
        return sessionManager.setMfaPassed(session)
    }

    /**
     * When the end-user of [session] skipped the second choice, or null where they have not.
     */
    suspend fun fetchSecondChoiceSkippedDateOrNull(session: InteractiveFlowSession): LocalDateTime? =
        enrollmentRepository.findBySessionId(session.id)?.secondChoiceSkippedDate

    /**
     * When the first choice of [session] was passed over, or null where it was not, or the end-user skipped it
     * themselves since.
     */
    suspend fun fetchFirstChoicePassedOverDateOrNull(session: InteractiveFlowSession): LocalDateTime? =
        enrollmentRepository.findBySessionId(session.id)?.firstChoicePassedOverDate

    private suspend fun passOver(session: OnGoingInteractiveFlowSession) {
        if (isOnSecondChoice(session)) {
            recordSecondChoiceSkipped(session)
            return
        }
        val passedOverDate = LocalDateTime.now()
        record(InteractiveFlowSessionStepMfaEnrollmentEntity(session.id, firstChoicePassedOverDate = passedOverDate)) {
            enrollmentRepository.updateFirstChoicePassedOverDate(session.id, passedOverDate)
        }
        try {
            sessionManager.setMfaPassed(session)
        } catch (failure: BusinessException) {
            if (failure.detailsId != CONCURRENT_MODIFICATION_DETAILS_ID) throw failure
            val current = sessionManager.fetchByIdOrNull(session.id)
            if (current !is OnGoingInteractiveFlowSession || !current.mfaPassed) throw failure
        }
    }

    private suspend fun recordSecondChoiceSkipped(session: OnGoingInteractiveFlowSession) {
        val skippedDate = LocalDateTime.now()
        record(InteractiveFlowSessionStepMfaEnrollmentEntity(session.id, secondChoiceSkippedDate = skippedDate)) {
            enrollmentRepository.updateSecondChoiceSkippedDate(session.id, skippedDate)
        }
    }

    /**
     * Set a date on the record of the session of [entity] through [update], creating the record as [entity] where
     * there is none yet.
     */
    private suspend fun record(entity: InteractiveFlowSessionStepMfaEnrollmentEntity, update: suspend () -> Int) {
        if (update() > 0) return
        try {
            enrollmentRepository.save(entity)
        } catch (failure: Exception) {
            // A concurrent write created the record first: the date is set on it instead.
            if (!failure.isRowAlreadyThere()) throw failure
            update()
        }
    }

    /**
     * The methods [session] offers to enroll that it has not enrolled, and that its account does not hold, whatever its
     * browser can use: one left that the browser cannot use is passed over by the selection page, as a skip of it
     * would be, rather than settled by nothing, so that what the pages say later does not bring it back.
     */
    private suspend fun getMethodsLeftToEnroll(session: OnGoingInteractiveFlowSession): List<MfaMethodType> {
        val held = session.userId?.let { mfaManager.findEnrolledMethodTypes(it) }.orEmpty()
        return getOfferedMethodTypes(session).filter { it.enrollmentStep !in session.steps && it !in held }
    }

    private fun toAvailableMethod(type: MfaMethodType) = AvailableMfaMethod(type = type, page = type.enrollmentPage)
}
