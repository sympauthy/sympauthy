package com.sympauthy.api.flow

import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "Passkey the browser answered `navigator.credentials.get` with, as its `toJSON` serializes it. " +
        WEBAUTHN_JSON_DESCRIPTION
)
@Serdeable
data class PasskeyAssertionInputResource(
    @get:Schema(description = "Identifier of the credential.")
    @get:JsonProperty("id")
    val id: String?,
    @get:Schema(name = "rawId", description = "Identifier of the credential.")
    @get:JsonProperty("rawId")
    val rawId: String?,
    @get:Schema(description = "Type of the credential.")
    @get:JsonProperty("type")
    val type: String?,
    @get:Schema(description = "What the authenticator signed.")
    @get:JsonProperty("response")
    val response: PasskeyAssertionResponseInputResource?
)

@Schema(description = "What an authenticator signed with a passkey. " + WEBAUTHN_JSON_DESCRIPTION)
@Serdeable
data class PasskeyAssertionResponseInputResource(
    @get:Schema(name = "clientDataJSON", description = "Data the browser collected and the passkey signed.")
    @get:JsonProperty("clientDataJSON")
    val clientDataJson: String?,
    @get:Schema(name = "authenticatorData", description = "Data the authenticator signed.")
    @get:JsonProperty("authenticatorData")
    val authenticatorData: String?,
    @get:Schema(description = "Signature the passkey made.")
    @get:JsonProperty("signature")
    val signature: String?,
    @get:Schema(
        name = "userHandle",
        description = "Identifier of the user the passkey was created for. When absent, the passkey is not " +
            "checked against it."
    )
    @get:JsonProperty("userHandle")
    val userHandle: String?
)

@Schema(
    description = "Passkey the browser answered `navigator.credentials.create` with, as its `toJSON` serializes it. " +
        WEBAUTHN_JSON_DESCRIPTION
)
@Serdeable
data class PasskeyRegistrationInputResource(
    @get:Schema(description = "Identifier of the credential.")
    @get:JsonProperty("id")
    val id: String?,
    @get:Schema(name = "rawId", description = "Identifier of the credential.")
    @get:JsonProperty("rawId")
    val rawId: String?,
    @get:Schema(description = "Type of the credential.")
    @get:JsonProperty("type")
    val type: String?,
    @get:Schema(
        name = "authenticatorAttachment",
        description = "Where the passkey lives: `platform` for the device it was created on, `cross-platform` " +
            "for a security key or a phone. When absent, the passkey is taken to live in the device."
    )
    @get:JsonProperty("authenticatorAttachment")
    val authenticatorAttachment: String?,
    @get:Schema(description = "What the authenticator attested.")
    @get:JsonProperty("response")
    val response: PasskeyRegistrationResponseInputResource?
)

@Schema(description = "What an authenticator attested of a passkey it created. " + WEBAUTHN_JSON_DESCRIPTION)
@Serdeable
data class PasskeyRegistrationResponseInputResource(
    @get:Schema(name = "clientDataJSON", description = "Data the browser collected and the authenticator signed.")
    @get:JsonProperty("clientDataJSON")
    val clientDataJson: String?,
    @get:Schema(name = "attestationObject", description = "Attestation of the passkey the authenticator created.")
    @get:JsonProperty("attestationObject")
    val attestationObject: String?,
    @get:Schema(description = "Ways the browser may reach the authenticator. When absent, none is recorded.")
    @get:JsonProperty("transports")
    val transports: List<String>?
)
