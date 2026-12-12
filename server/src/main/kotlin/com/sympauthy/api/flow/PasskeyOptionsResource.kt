package com.sympauthy.api.flow

import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

/**
 * Description every resource carrying WebAuthn's JSON ends with: why its members are not spelled as every other
 * member of this API is.
 */
const val WEBAUTHN_JSON_DESCRIPTION = "Its members are the ones the WebAuthn JSON serialization names, spelled as it " +
    "spells them, and every binary value is encoded in base64url without padding."

@Schema(
    description = "Options asking the browser for a passkey, to pass to " +
        "`PublicKeyCredential.parseRequestOptionsFromJSON` and then to `navigator.credentials.get`. " +
        WEBAUTHN_JSON_DESCRIPTION
)
@Serdeable
data class PasskeyRequestOptionsResource(
    @get:Schema(description = "Challenge the passkey signs.")
    @get:JsonProperty("challenge")
    val challenge: String,
    @get:Schema(name = "rpId", description = "Domain passkeys are created for.")
    @get:JsonProperty("rpId")
    val rpId: String,
    @get:Schema(
        name = "allowCredentials",
        description = "Passkeys the browser may use. Absent when it may use any passkey it holds for this server."
    )
    @get:JsonProperty("allowCredentials")
    val allowCredentials: List<PasskeyCredentialDescriptorResource>? = null,
    @get:Schema(
        name = "userVerification",
        description = "Whether the end-user must unlock the passkey.",
        allowableValues = ["required"]
    )
    @get:JsonProperty("userVerification")
    val userVerification: String
)

@Schema(
    description = "Options asking the browser to create a passkey, to pass to " +
        "`PublicKeyCredential.parseCreationOptionsFromJSON` and then to `navigator.credentials.create`. " +
        WEBAUTHN_JSON_DESCRIPTION
)
@Serdeable
data class PasskeyCreationOptionsResource(
    @get:Schema(description = "This server, as the passkey is created for it.")
    @get:JsonProperty("rp")
    val rp: PasskeyRelyingPartyResource,
    @get:Schema(description = "The user the passkey is created for.")
    @get:JsonProperty("user")
    val user: PasskeyUserResource,
    @get:Schema(description = "Challenge the authenticator signs.")
    @get:JsonProperty("challenge")
    val challenge: String,
    @get:Schema(name = "pubKeyCredParams", description = "Algorithms the passkey may be created with.")
    @get:JsonProperty("pubKeyCredParams")
    val pubKeyCredParams: List<PasskeyCredentialParametersResource>,
    @get:Schema(
        name = "excludeCredentials",
        description = "Passkeys the user already holds, which the authenticator does not create again."
    )
    @get:JsonProperty("excludeCredentials")
    val excludeCredentials: List<PasskeyCredentialDescriptorResource>,
    @get:Schema(
        name = "authenticatorSelection",
        description = "What the authenticator creating the passkey must do."
    )
    @get:JsonProperty("authenticatorSelection")
    val authenticatorSelection: PasskeyAuthenticatorSelectionResource,
    @get:Schema(
        description = "Attestation this server asks for.",
        allowableValues = ["none"]
    )
    @get:JsonProperty("attestation")
    val attestation: String
)

@Schema(description = "This server, as a passkey is created for it. " + WEBAUTHN_JSON_DESCRIPTION)
@Serdeable
data class PasskeyRelyingPartyResource(
    @get:Schema(description = "Domain passkeys are created for.")
    @get:JsonProperty("id")
    val id: String,
    @get:Schema(description = "Name the authenticator shows for this server.")
    @get:JsonProperty("name")
    val name: String
)

@Schema(description = "The user a passkey is created for. " + WEBAUTHN_JSON_DESCRIPTION)
@Serdeable
data class PasskeyUserResource(
    @get:Schema(description = "Identifier of the user, which the authenticator returns when the passkey is used.")
    @get:JsonProperty("id")
    val id: String,
    @get:Schema(description = "Name the authenticator shows for the user.")
    @get:JsonProperty("name")
    val name: String,
    @get:Schema(name = "displayName", description = "Name the authenticator shows for the user.")
    @get:JsonProperty("displayName")
    val displayName: String
)

@Schema(description = "An algorithm a passkey may be created with. " + WEBAUTHN_JSON_DESCRIPTION)
@Serdeable
data class PasskeyCredentialParametersResource(
    @get:Schema(description = "Type of the credential.", allowableValues = ["public-key"])
    @get:JsonProperty("type")
    val type: String,
    @get:Schema(
        description = "Identifier of the algorithm, as COSE numbers it.",
        allowableValues = ["-7", "-8", "-257"]
    )
    @get:JsonProperty("alg")
    val alg: Long
)

@Schema(description = "A passkey, named by its credential id. " + WEBAUTHN_JSON_DESCRIPTION)
@Serdeable
data class PasskeyCredentialDescriptorResource(
    @get:Schema(description = "Type of the credential.", allowableValues = ["public-key"])
    @get:JsonProperty("type")
    val type: String,
    @get:Schema(description = "Identifier of the credential.")
    @get:JsonProperty("id")
    val id: String
)

@Schema(description = "What the authenticator creating a passkey must do. " + WEBAUTHN_JSON_DESCRIPTION)
@Serdeable
data class PasskeyAuthenticatorSelectionResource(
    @get:Schema(
        name = "residentKey",
        description = "Whether the passkey must be discoverable.",
        allowableValues = ["required"]
    )
    @get:JsonProperty("residentKey")
    val residentKey: String,
    @get:Schema(name = "requireResidentKey", description = "Whether the passkey must be discoverable.")
    @get:JsonProperty("requireResidentKey")
    val requireResidentKey: Boolean,
    @get:Schema(
        name = "userVerification",
        description = "Whether the end-user must unlock the passkey.",
        allowableValues = ["required"]
    )
    @get:JsonProperty("userVerification")
    val userVerification: String
)
