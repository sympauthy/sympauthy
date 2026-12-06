package com.sympauthy.business.audience.manager

import com.sympauthy.business.audience.model.Audience
import com.sympauthy.config.audience.AudiencesConfig
import com.sympauthy.config.audience.orThrow
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Singleton
class AudienceManager(
    @Inject private val audiencesConfig: AudiencesConfig
) {

    fun listAudiences(): List<Audience> {
        return audiencesConfig.orThrow().audiences
    }

    fun findAudienceByIdOrNull(id: String): Audience? {
        return listAudiences().firstOrNull { it.id == id }
    }
}
