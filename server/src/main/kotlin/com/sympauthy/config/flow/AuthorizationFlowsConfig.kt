package com.sympauthy.config.flow

import com.sympauthy.business.flow.AuthorizationFlow
import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.config.Config
import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.config.exception.InvalidConfigException

sealed class AuthorizationFlowsConfig(
    configurationErrors: List<ConfigurationException>? = null
) : Config(configurationErrors)

class DisabledAuthorizationFlowsConfig(
    configurationErrors: List<ConfigurationException>
) : AuthorizationFlowsConfig(configurationErrors)

class EnabledAuthorizationFlowsConfig(
    /**
     * The interactive flow bundled with this authorization server, whose pages it serves itself.
     */
    val bundledFlow: InteractiveFlow,
    configuredFlows: List<AuthorizationFlow>
) : AuthorizationFlowsConfig() {

    /**
     * Every flow this authorization server serves, the bundled one first.
     */
    val flows: List<AuthorizationFlow> = listOf(bundledFlow) + configuredFlows
}

fun AuthorizationFlowsConfig.orThrow(): EnabledAuthorizationFlowsConfig {
    return when (this) {
        is EnabledAuthorizationFlowsConfig -> this
        is DisabledAuthorizationFlowsConfig -> throw InvalidConfigException()
    }
}
