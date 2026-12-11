package com.sympauthy.config.claim

import com.sympauthy.business.claim.Claim
import com.sympauthy.config.Config
import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.config.exception.InvalidConfigException

sealed class ClaimsConfig(
    configurationErrors: List<ConfigurationException>? = null
) : Config(configurationErrors)

data class EnabledClaimsConfig(
    val claims: List<Claim>
) : ClaimsConfig()

class DisabledClaimsConfig(
    configurationErrors: List<ConfigurationException>
) : ClaimsConfig(configurationErrors)

fun ClaimsConfig.orThrow(): EnabledClaimsConfig {
    return when (this) {
        is EnabledClaimsConfig -> this
        is DisabledClaimsConfig -> throw InvalidConfigException()
    }
}
