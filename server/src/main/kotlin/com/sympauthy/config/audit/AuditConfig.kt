package com.sympauthy.config.audit

import com.sympauthy.config.Config
import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.config.exception.InvalidConfigException
import java.time.Duration

sealed class AuditConfig(
    configurationErrors: List<ConfigurationException>? = null
) : Config(configurationErrors)

data class EnabledAuditConfig(
    /**
     * How long a security event is kept, and how long its export to the collector is retried.
     */
    val retention: Duration
) : AuditConfig()

class DisabledAuditConfig(
    configurationErrors: List<ConfigurationException>
) : AuditConfig(configurationErrors)

fun AuditConfig.orThrow(): EnabledAuditConfig {
    return when (this) {
        is EnabledAuditConfig -> this
        is DisabledAuditConfig -> throw InvalidConfigException()
    }
}
