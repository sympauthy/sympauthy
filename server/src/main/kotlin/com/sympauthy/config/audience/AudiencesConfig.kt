package com.sympauthy.config.audience

import com.sympauthy.business.audience.Audience
import com.sympauthy.config.Config
import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.config.exception.InvalidConfigException

sealed class AudiencesConfig(
    configurationErrors: List<ConfigurationException>? = null
) : Config(configurationErrors)

data class EnabledAudiencesConfig(
    val audiences: List<Audience>
) : AudiencesConfig()

class DisabledAudiencesConfig(
    configurationErrors: List<ConfigurationException>
) : AudiencesConfig(configurationErrors)

fun AudiencesConfig.orThrow(): EnabledAudiencesConfig {
    return when (this) {
        is EnabledAudiencesConfig -> this
        is DisabledAudiencesConfig -> throw InvalidConfigException()
    }
}
