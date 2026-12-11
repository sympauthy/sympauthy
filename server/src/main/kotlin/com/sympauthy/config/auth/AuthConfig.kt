package com.sympauthy.config.auth

import com.sympauthy.config.Config
import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.config.exception.InvalidConfigException

sealed class AuthConfig(
    configurationErrors: List<ConfigurationException>? = null
) : Config(configurationErrors)

data class EnabledAuthConfig(
    val issuer: String,
    val token: TokenConfig,
    val authorizationCode: AuthorizationCodeConfig,
    val interactiveFlow: InteractiveFlowConfig,
    val grant: GrantConfig,
    /**
     * The claim IDs that identify an account, any one of which does so on its own
     * (`docs/design/identifier-claims.md`).
     */
    val identifierClaims: List<String>,
    val userMergingEnabled: Boolean,
    val byPassword: ByPasswordConfig
) : AuthConfig() {

    /**
     * Whether an account signs in and signs up with a password: authenticating by password is enabled, and an
     * identifier claim names the login the password is typed with.
     */
    val passwordEnabled: Boolean
        get() = byPassword.enabled && identifierClaims.isNotEmpty()
}

class DisabledAuthConfig(
    configurationErrors: List<ConfigurationException>
) : AuthConfig(configurationErrors)

fun AuthConfig.orThrow(): EnabledAuthConfig {
    return when (this) {
        is EnabledAuthConfig -> this
        is DisabledAuthConfig -> throw InvalidConfigException()
    }
}
