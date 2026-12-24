package com.sympauthy.api.admin.audience

import com.sympauthy.business.audience.Audience
import com.sympauthy.platform.wireName
import jakarta.inject.Singleton

@Singleton
class AdminAudienceResourceMapper {

    fun toResource(audience: Audience, clientsCount: Int): AdminAudienceResource {
        return AdminAudienceResource(
            audienceId = audience.id,
            tokenAudience = audience.tokenAudience,
            signUpEnabled = audience.signUpEnabled,
            invitationEnabled = audience.invitationEnabled,
            firstPartyConsent = audience.firstPartyConsent.wireName,
            clientsCount = clientsCount,
        )
    }
}
