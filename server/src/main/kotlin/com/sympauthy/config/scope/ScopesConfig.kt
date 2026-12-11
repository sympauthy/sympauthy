package com.sympauthy.config.scope

import com.sympauthy.business.scope.EnabledScope
import com.sympauthy.business.scope.Scope
import com.sympauthy.config.Config
import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.config.exception.InvalidConfigException

sealed class ScopesConfig(
    configurationErrors: List<ConfigurationException>? = null
) : Config(configurationErrors)

data class EnabledScopesConfig(
    /**
     * Every scope this authorization server knows about: the ones the deployment defined, the
     * built-in ones the server contributes itself, and the ones the deployment turned off.
     */
    val scopes: List<Scope>
) : ScopesConfig() {

    /**
     * The half of [scopes] this server serves, which is what a caller may name: a client's allowed
     * scopes, a granting rule's scopes. Validating what a scope the deployment turned off is
     * configured with needs [scopes] instead, and so does listing them.
     */
    val enabledScopes: List<EnabledScope> = scopes.filterIsInstance<EnabledScope>()
}

class DisabledScopesConfig(
    configurationErrors: List<ConfigurationException>
) : ScopesConfig(configurationErrors)

fun ScopesConfig.orThrow(): EnabledScopesConfig {
    return when (this) {
        is EnabledScopesConfig -> this
        is DisabledScopesConfig -> throw InvalidConfigException()
    }
}

fun ScopesConfig.orNull(): EnabledScopesConfig? {
    return this as? EnabledScopesConfig
}
