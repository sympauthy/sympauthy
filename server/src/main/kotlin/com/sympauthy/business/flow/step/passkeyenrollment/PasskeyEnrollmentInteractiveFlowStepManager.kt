package com.sympauthy.business.flow.step.passkeyenrollment

import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.passkey.InteractiveFlowSessionPasskeyManager
import com.sympauthy.business.flow.passkey.PasskeyCreationOptions
import com.sympauthy.business.mfa.PasskeyRegistration
import com.sympauthy.business.user.User
import com.sympauthy.exception.toOutcome
import com.sympauthy.platform.telemetry.AuthenticationMetrics
import com.sympauthy.platform.telemetry.AuthenticationMetrics.Companion.ENROLLMENT
import com.sympauthy.platform.telemetry.AuthenticationMetrics.Companion.PASSKEY
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * Manager of the passkey enrollment step: what its page hands the browser to create a passkey, and registering the
 * passkey the browser created.
 */
@Singleton
class PasskeyEnrollmentInteractiveFlowStepManager(
    @Inject private val passkeyManager: InteractiveFlowSessionPasskeyManager,
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val authenticationMetrics: AuthenticationMetrics
) {

    /**
     * What the enrollment page hands the browser for it to create a passkey of [user] in [session], answering the
     * challenge [session] already issued on every load, until a passkey is registered with it.
     *
     * Throws the recoverable `flow.passkey.disabled` while passkeys are not enabled.
     */
    suspend fun getCreationOptions(session: OnGoingInteractiveFlowSession, user: User): PasskeyCreationOptions {
        passkeyManager.checkEnabled()
        return passkeyManager.getCreationOptions(session, user)
    }

    /**
     * Register the passkey [registration] created as one of [user]'s, and return [session] as it now stands.
     *
     * Registering it also passes the second factor of the [session], where it has not passed it already: a passkey
     * created with user verification proves the end-user unlocked it. Where the end-user registered it from the
     * enrollment selection page, the [InteractiveFlowStep.PASSKEY_ENROLLMENT] step is put right after that selection,
     * which it settles.
     *
     * Throws the recoverable `flow.passkey.disabled` while passkeys are not enabled, recording nothing, and the
     * recoverable `flow.passkey.enrollment.invalid` where the registration does not verify.
     */
    suspend fun register(
        session: OnGoingInteractiveFlowSession,
        user: User,
        registration: PasskeyRegistration
    ): OnGoingInteractiveFlowSession {
        passkeyManager.checkEnabled()
        return authenticationMetrics.recordAttempt(PASSKEY, null, ENROLLMENT, Throwable::toOutcome) {
            passkeyManager.register(session, user, registration)
                ?: throw recoverableBusinessExceptionOf(
                    detailsId = "flow.passkey.enrollment.invalid",
                    descriptionId = "description.flow.passkey.enrollment.invalid"
                )
            val enrolled = sessionManager.insertStepIfMissingAfter(
                session,
                InteractiveFlowStep.PASSKEY_ENROLLMENT,
                InteractiveFlowStep.MFA_ENROLLMENT
            )
            // A second method enrolled from the second choice leaves the moment the first passed the second factor.
            if (enrolled.mfaPassed) enrolled else sessionManager.setMfaPassed(enrolled)
        }
    }
}
