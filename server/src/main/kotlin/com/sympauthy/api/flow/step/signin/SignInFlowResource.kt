package com.sympauthy.api.flow.step.signin

import com.fasterxml.jackson.annotation.JsonProperty
import com.sympauthy.api.flow.PasskeyRequestOptionsResource
import com.sympauthy.api.flow.PasswordResource
import com.sympauthy.api.flow.ProviderResource
import com.sympauthy.api.flow.STEP_BACK_URL_DESCRIPTION
import com.sympauthy.api.flow.STEP_CANCEL_URL_DESCRIPTION
import com.sympauthy.api.flow.STEP_REDIRECT_URL_DESCRIPTION
import com.sympauthy.api.flow.STEP_URL_STATE_DESCRIPTION
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "Configuration of the sign-in step, or the `redirect_url` to send the browser to instead. " +
        STEP_URL_STATE_DESCRIPTION
)
@Serdeable
data class SignInFlowResource(
    @get:Schema(
        description = "Configuration of signing in with a password. Absent when signing in with a password is " +
            "disabled, when the end-user is re-authenticating and their user has no password, or when " +
            "`redirect_url` is present."
    )
    val password: PasswordResource? = null,
    @get:Schema(
        description = "Providers the end-user can sign in with; when re-authenticating, only those linked to " +
            "their user. Absent when there is none, or when `redirect_url` is present."
    )
    val providers: List<ProviderResource>? = null,
    @get:Schema(
        description = "Options asking the browser for a passkey to sign in with, before any identifier is typed; " +
            "when re-authenticating, for one of the passkeys of their user only. Absent when " +
            "`mfa.passkey.enabled` is not `true` in the configuration, when the end-user is re-authenticating and " +
            "their user holds no passkey, or when `redirect_url` is present."
    )
    @get:JsonProperty("passkey")
    val passkey: PasskeyRequestOptionsResource? = null,
    @get:Schema(
        name = "sign_up_redirect_url",
        description = "URL of the sign-up step, for an end-user who has no user yet. Absent when the client's " +
            "audience does not allow signing up, when signing up with a password is disabled and no provider " +
            "is enabled, when the flow configures no sign-up step, when the end-user is re-authenticating, or " +
            "when `redirect_url` is present."
    )
    @get:JsonProperty("sign_up_redirect_url")
    val signUpRedirectUrl: String? = null,
    @get:Schema(
        name = "reset_password_redirect_url",
        description = "URL of the step where an end-user who forgot their password asks to reset it. Absent " +
            "when the flow configures no reset steps, when this server sends no mail, when signing in with a " +
            "password is disabled, when the end-user is re-authenticating, when an invitation started the flow, " +
            "or when `redirect_url` is present."
    )
    @get:JsonProperty("reset_password_redirect_url")
    val resetPasswordRedirectUrl: String? = null,
    @get:Schema(
        name = "link_provider",
        description = "The provider the session will link to the account once the end-user has signed in to it. " +
            "Present while the end-user is re-authenticating ahead of a provider link: a link a client asked " +
            "for, or one this server asks for because the provider the end-user signed in with asserted the " +
            "identifier of an existing account. Absent otherwise, and when `redirect_url` is present."
    )
    @get:JsonProperty("link_provider")
    val linkProvider: LinkProviderReferenceResource? = null,
    @get:Schema(
        name = "cancel_url",
        description = STEP_CANCEL_URL_DESCRIPTION + " Absent too when `redirect_url` is present."
    )
    @get:JsonProperty("cancel_url")
    val cancelUrl: String? = null,
    @get:Schema(
        name = "back_url",
        description = STEP_BACK_URL_DESCRIPTION + " Absent too when `redirect_url` is present."
    )
    @get:JsonProperty("back_url")
    val backUrl: String? = null,
    @get:Schema(
        name = "redirect_url",
        description = STEP_REDIRECT_URL_DESCRIPTION + " Absent when the end-user is expected to sign in on this " +
            "step."
    )
    @get:JsonProperty("redirect_url")
    val redirectUrl: String? = null
)
