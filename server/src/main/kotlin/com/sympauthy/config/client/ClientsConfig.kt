package com.sympauthy.config.client

import com.sympauthy.business.client.Client
import com.sympauthy.config.Config
import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.config.exception.InvalidConfigException

sealed class ClientsConfig(
    configurationErrors: List<ConfigurationException>? = null
) : Config(configurationErrors)

data class EnabledClientsConfig(
    val clients: List<Client>
) : ClientsConfig()

class DisabledClientsConfig(
    configurationErrors: List<ConfigurationException>
) : ClientsConfig(configurationErrors)

fun ClientsConfig.orThrow(): EnabledClientsConfig {
    return when (this) {
        is EnabledClientsConfig -> this
        is DisabledClientsConfig -> throw InvalidConfigException()
    }
}
