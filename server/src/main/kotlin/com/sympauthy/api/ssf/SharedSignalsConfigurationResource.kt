package com.sympauthy.api.ssf

import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.ExternalDocumentation
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "Metadata of this server as a transmitter, as OpenID Shared Signals Framework 1.0 §7.1 defines " +
        "it.",
    externalDocs = ExternalDocumentation(
        description = "OpenID Shared Signals Framework 1.0, §7.1",
        url = "https://openid.net/specs/openid-sharedsignals-framework-1_0.html#section-7.1"
    )
)
@Serdeable
data class SharedSignalsConfigurationResource(
    @get:Schema(description = "Version of the specification this server implements.", allowableValues = ["1_0"])
    @get:JsonProperty("spec_version")
    val specVersion: String,
    @get:Schema(description = "Issuer of every event this server transmits, `auth.issuer`.")
    @get:JsonProperty("issuer")
    val issuer: String,
    @get:Schema(description = "URL of the key set holding the public keys that verify the events.")
    @get:JsonProperty("jwks_uri")
    val jwksUri: String,
    @get:ArraySchema(
        arraySchema = Schema(description = "Delivery methods this server delivers events with: push alone."),
        schema = Schema(allowableValues = [PUSH_DELIVERY_METHOD])
    )
    @get:JsonProperty("delivery_methods_supported")
    val deliveryMethodsSupported: List<String>,
    @get:Schema(description = "URL of the stream configuration endpoint.")
    @get:JsonProperty("configuration_endpoint")
    val configurationEndpoint: String,
    @get:Schema(description = "URL of the stream status endpoint.")
    @get:JsonProperty("status_endpoint")
    val statusEndpoint: String,
    @get:Schema(description = "URL of the verification endpoint.")
    @get:JsonProperty("verification_endpoint")
    val verificationEndpoint: String,
    @get:Schema(
        description = "Subjects a stream is sent events about: every person who consented to the audience of the " +
            "stream's client.",
        allowableValues = ["ALL"]
    )
    @get:JsonProperty("default_subjects")
    val defaultSubjects: String,
    @get:ArraySchema(
        arraySchema = Schema(
            description = "How a receiver is authorized at the stream endpoints: an OAuth 2.0 access token the " +
                "client obtains with the `client_credentials` grant, carrying the scope `ssf:stream:read`."
        )
    )
    @get:JsonProperty("authorization_schemes")
    val authorizationSchemes: List<AuthorizationSchemeResource>
)

@Schema(description = "An authorization scheme, named by the URN of its specification.")
@Serdeable
data class AuthorizationSchemeResource(
    @get:Schema(description = "URN of the specification.", allowableValues = ["urn:ietf:rfc:6749"])
    @get:JsonProperty("spec_urn")
    val specUrn: String
)
