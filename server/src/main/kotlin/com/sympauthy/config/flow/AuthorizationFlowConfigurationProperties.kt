package com.sympauthy.config.flow

import com.sympauthy.config.flow.AuthorizationFlowConfigurationProperties.Companion.AUTHORIZATION_FLOWS_KEY
import io.micronaut.context.annotation.EachProperty
import io.micronaut.context.annotation.Parameter

@EachProperty(AUTHORIZATION_FLOWS_KEY)
class AuthorizationFlowConfigurationProperties(
    @param:Parameter val id: String
) {
    var type: String? = null

    var root: String? = null
    var signIn: String? = null
    var collectClaims: String? = null
    var validateClaims: String? = null
    var error: String? = null

    /** Where sign-up is served. Required only where sign-up or invitation is enabled. */
    var signUp: String? = null

    /** Where the confirm page is served. Required only where a confirm-gated flow is configured. */
    var confirm: String? = null

    /**
     * Where the consent page is served. Required only on a flow serving a third-party client, or a first-party client
     * of an audience whose first-party consent is prompted.
     */
    var consent: String? = null

    /** Where a second factor is picked to enrol. Required only where a second factor is enabled. */
    var mfaSelectionForEnrollment: String? = null

    /** Where a second factor is picked to answer a challenge. Required only where a second factor is enabled. */
    var mfaSelectionForChallenge: String? = null

    /** Where a TOTP enrolment is completed. Required only where TOTP is enabled. */
    var mfaTotpEnroll: String? = null

    /** Where a TOTP challenge is answered. Required only where TOTP is enabled. */
    var mfaTotpChallenge: String? = null

    /** Where a passkey is enrolled. Required only where passkeys are enabled. */
    var mfaPasskeyEnroll: String? = null

    /** Where a passkey answers the challenge of a second factor. Required only where passkeys are enabled. */
    var mfaPasskeyChallenge: String? = null

    /** Where a person asks to reset a forgotten password. Named with the two below, or not at all. */
    var resetPassword: String? = null

    /** Where a person enters the code a reset sent. */
    var resetPasswordValidate: String? = null

    /** Where a person chooses the new password a reset sets. */
    var resetPasswordChoose: String? = null

    companion object {
        const val AUTHORIZATION_FLOWS_KEY = "flows"
    }
}
