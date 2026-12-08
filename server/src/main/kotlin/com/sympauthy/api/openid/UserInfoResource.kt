package com.sympauthy.api.openid

import com.fasterxml.jackson.annotation.JsonAnyGetter
import com.fasterxml.jackson.annotation.JsonProperty
import com.sympauthy.business.claim.OpenIdConnectClaimId.SUB
import com.sympauthy.business.claim.OpenIdConnectClaimId.UPDATED_AT
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.ExternalDocumentation
import io.swagger.v3.oas.annotations.media.Schema

/**
 * The claims are declared as additional properties rather than one property each, because the type a claim
 * is published as is the one the configuration declares it under, which a schema fixed at build time cannot
 * state. See `docs/design/claims.md`.
 */
@Schema(
    description = "Claims of the end-user the access token was issued for, OpenID Connect Core 1.0 §5.1. " +
        "Beside the members declared here, the response carries each claim the end-user consented to share " +
        "that the configuration publishes in it, under its identifier and as the type the configuration " +
        "declares it: the standard claims such as `name`, `email` with `email_verified`, and `address`, and " +
        "the claims the configuration defines beyond them. A claim the user holds no value for is absent.",
    externalDocs = ExternalDocumentation(
        description = "OpenID Connect Core 1.0, §5.1",
        url = "https://openid.net/specs/openid-connect-core-1_0.html#StandardClaims"
    ),
    additionalProperties = Schema.AdditionalPropertiesValue.TRUE
)
@Serdeable
data class UserInfoResource(
    @get:Schema(
        description = "Identifier of the user the access token was issued for.",
    )
    @get:JsonProperty(SUB)
    val sub: String,
    @get:Schema(
        description = "Time at which a claim value of the user was last collected, in seconds since the Unix " +
            "epoch. Absent when none was ever collected."
    )
    @get:JsonProperty(UPDATED_AT)
    val updatedAt: Long?,
    /**
     * The claims published in this response, each under the name it travels by, serialized beside the
     * members above rather than under a member of its own.
     *
     * Hidden from the schema because it is not a member a client ever reads: what it holds is declared on
     * the class as additional properties, which is what the response actually carries.
     */
    @get:Schema(hidden = true)
    @get:JsonAnyGetter
    val claims: Map<String, Any>
) {
    companion object {
        /**
         * The JSON members this resource declares, and therefore the names [claims] may not be written under:
         * a value published twice under one name is a response whose reader picks.
         */
        val DECLARED_MEMBERS: Set<String> = setOf(SUB, UPDATED_AT)
    }
}
