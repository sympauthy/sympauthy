package com.sympauthy.config.admin

import com.sympauthy.config.Config
import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.config.exception.InvalidConfigException

sealed class AdminConfig(
    configurationErrors: List<ConfigurationException>? = null
) : Config(configurationErrors)

data class EnabledAdminConfig(
    val enabled: Boolean,
    val integratedUi: Boolean,
    /**
     * ID of the audience that admin scopes are bound to.
     * Only clients in this audience can request or receive admin scopes.
     */
    val audienceId: String
) : AdminConfig()

class DisabledAdminConfig(
    configurationErrors: List<ConfigurationException>
) : AdminConfig(configurationErrors)

fun AdminConfig.orThrow(): EnabledAdminConfig {
    return when (this) {
        is EnabledAdminConfig -> this
        is DisabledAdminConfig -> throw InvalidConfigException()
    }
}
