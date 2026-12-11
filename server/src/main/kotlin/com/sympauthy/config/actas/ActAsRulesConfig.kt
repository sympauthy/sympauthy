package com.sympauthy.config.actas

import com.sympauthy.business.actas.ActAsRule
import com.sympauthy.config.Config
import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.config.exception.InvalidConfigException

sealed class ActAsRulesConfig(
    configurationErrors: List<ConfigurationException>? = null
) : Config(configurationErrors)

data class EnabledActAsRulesConfig(
    val actAsRules: List<ActAsRule>
) : ActAsRulesConfig()

class DisabledActAsRulesConfig(
    configurationErrors: List<ConfigurationException>
) : ActAsRulesConfig(configurationErrors)

fun ActAsRulesConfig.orThrow(): EnabledActAsRulesConfig {
    return when (this) {
        is EnabledActAsRulesConfig -> this
        is DisabledActAsRulesConfig -> throw InvalidConfigException()
    }
}
