package com.sympauthy.config.scope

import com.sympauthy.business.scope.ScopePublicationPlace
import com.sympauthy.config.Config
import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.config.exception.InvalidConfigException

sealed class ScopeTemplatesConfig(
    configurationErrors: List<ConfigurationException>? = null
) : Config(configurationErrors)

data class EnabledScopeTemplatesConfig(
    val templates: Map<String, ScopeTemplate>
) : ScopeTemplatesConfig()

class DisabledScopeTemplatesConfig(
    configurationErrors: List<ConfigurationException>
) : ScopeTemplatesConfig(configurationErrors)

fun ScopeTemplatesConfig.orThrow(): EnabledScopeTemplatesConfig {
    return when (this) {
        is EnabledScopeTemplatesConfig -> this
        is DisabledScopeTemplatesConfig -> throw InvalidConfigException()
    }
}

fun ScopeTemplatesConfig.orNull(): EnabledScopeTemplatesConfig? {
    return this as? EnabledScopeTemplatesConfig
}

/**
 * A validated scope template holding default values for scope configurations.
 *
 * All properties are nullable since a template only needs to define the values it wants to provide as defaults.
 */
data class ScopeTemplate(
    val id: String,
    val enabled: Boolean?,
    val publishedIn: Set<ScopePublicationPlace>?,
    val type: String?,
    val audienceId: String?
)
