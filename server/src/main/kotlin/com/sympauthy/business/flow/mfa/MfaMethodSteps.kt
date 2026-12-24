package com.sympauthy.business.flow.mfa

import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.mfa.MfaMethodType

/**
 * The step a session enrolls [this] method in, right after [InteractiveFlowStep.MFA_ENROLLMENT].
 */
val MfaMethodType.enrollmentStep: InteractiveFlowStep
    get() = when (this) {
        MfaMethodType.TOTP -> InteractiveFlowStep.TOTP_ENROLLMENT
        MfaMethodType.PASSKEY -> InteractiveFlowStep.PASSKEY_ENROLLMENT
    }

/**
 * The page [this] method is enrolled on.
 */
val MfaMethodType.enrollmentPage: InteractiveFlowStepPage
    get() = when (this) {
        MfaMethodType.TOTP -> InteractiveFlowStepPage.MfaTotpEnroll
        MfaMethodType.PASSKEY -> InteractiveFlowStepPage.MfaPasskeyEnroll
    }

/**
 * The step a session answers [this] method's challenge in, right after [InteractiveFlowStep.MFA_CHALLENGE].
 */
val MfaMethodType.challengeStep: InteractiveFlowStep
    get() = when (this) {
        MfaMethodType.TOTP -> InteractiveFlowStep.TOTP_CHALLENGE
        MfaMethodType.PASSKEY -> InteractiveFlowStep.PASSKEY_CHALLENGE
    }

/**
 * The page [this] method's challenge is answered on.
 */
val MfaMethodType.challengePage: InteractiveFlowStepPage
    get() = when (this) {
        MfaMethodType.TOTP -> InteractiveFlowStepPage.MfaTotpChallenge
        MfaMethodType.PASSKEY -> InteractiveFlowStepPage.MfaPasskeyChallenge
    }

/**
 * The steps a session enrolls a method in, one per method.
 */
val ENROLLMENT_STEPS: Set<InteractiveFlowStep> = MfaMethodType.entries.map { it.enrollmentStep }.toSet()

/**
 * The steps a session answers a method's challenge in, one per method.
 */
val CHALLENGE_STEPS: Set<InteractiveFlowStep> = MfaMethodType.entries.map { it.challengeStep }.toSet()

/**
 * Whether the browser of [this] session can use [type]: any method but a passkey, and a passkey unless the pages of the
 * session said their browser cannot use one. Pages that said nothing are taken to run in a browser that can, as every
 * browser was before pages could say it.
 *
 * Everything offering a method to a session asks it here, so that no step decides what its browser can use apart.
 */
fun InteractiveFlowSession.canUse(type: MfaMethodType): Boolean = when (type) {
    MfaMethodType.TOTP -> true
    MfaMethodType.PASSKEY -> passkeyUsable != false
}

/**
 * Whether [this] session carries the step of a method to enroll, which follows the choice of one: the method the
 * end-user picked there, or the one method there was to pick.
 */
val InteractiveFlowSession.hasEnrollmentStep: Boolean
    get() = steps.any { it in ENROLLMENT_STEPS }

/**
 * Whether [this] session carries the step of a method's challenge, which follows the choice of one.
 */
val InteractiveFlowSession.hasChallengeStep: Boolean
    get() = steps.any { it in CHALLENGE_STEPS }

/**
 * Whether [this] session proved a second factor: it passed its MFA step, and not by skipping the choice of a method to
 * enroll or by passing it over, neither of which enrolls anything. A method enrolled from that choice is the method's
 * step following it, and a challenge answered is its own step, so a session carrying the choice and neither of those
 * steps passed it without one.
 */
val OnGoingInteractiveFlowSession.secondFactorProven: Boolean
    get() = mfaPassed && (InteractiveFlowStep.MFA_ENROLLMENT !in steps || hasEnrollmentStep || hasChallengeStep)
