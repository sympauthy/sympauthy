package com.sympauthy.config.receiver

import com.sympauthy.business.receiver.Receiver
import com.sympauthy.config.Config
import com.sympauthy.config.exception.ConfigurationException

sealed class ReceiversConfig(
    configurationErrors: List<ConfigurationException>? = null
) : Config(configurationErrors)

data class EnabledReceiversConfig(
    val receivers: List<Receiver>
) : ReceiversConfig()

class DisabledReceiversConfig(
    configurationErrors: List<ConfigurationException>
) : ReceiversConfig(configurationErrors)
