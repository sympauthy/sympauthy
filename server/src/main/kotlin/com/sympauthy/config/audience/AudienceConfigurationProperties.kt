package com.sympauthy.config.audience

import com.sympauthy.config.audience.AudienceConfigurationProperties.Companion.AUDIENCES_KEY
import io.micronaut.context.annotation.EachProperty
import io.micronaut.context.annotation.Parameter

/**
 * Configuration of an audience that groups client applications sharing consent, scopes, and claims.
 */
@EachProperty(AUDIENCES_KEY)
class AudienceConfigurationProperties(
    @param:Parameter val id: String
) {
    var tokenAudience: String? = null
    var signUpEnabled: String? = null
    var invitationEnabled: String? = null
    var firstPartyConsent: String? = null

    companion object {
        const val AUDIENCES_KEY = "audiences"
    }
}
