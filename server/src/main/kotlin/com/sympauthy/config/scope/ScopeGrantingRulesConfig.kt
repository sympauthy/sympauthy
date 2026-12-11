package com.sympauthy.config.scope

import com.sympauthy.business.scope.granting.ScopeGrantingRule
import com.sympauthy.config.Config
import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.config.exception.InvalidConfigException

sealed class ScopeGrantingRulesConfig(
    configurationErrors: List<ConfigurationException>? = null
) : Config(configurationErrors)

data class EnabledScopeGrantingRulesConfig(
    val userScopeGrantingRules: List<ScopeGrantingRule>,
    val clientScopeGrantingRules: List<ScopeGrantingRule>
) : ScopeGrantingRulesConfig()

class DisabledScopeGrantingRulesConfig(
    configurationErrors: List<ConfigurationException>
) : ScopeGrantingRulesConfig(configurationErrors)

fun ScopeGrantingRulesConfig.orThrow(): EnabledScopeGrantingRulesConfig {
    return when (this) {
        is EnabledScopeGrantingRulesConfig -> this
        is DisabledScopeGrantingRulesConfig -> throw InvalidConfigException()
    }
}
