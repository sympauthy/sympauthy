package com.sympauthy.config.invitation

import com.sympauthy.business.audience.Audience
import com.sympauthy.config.Config
import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.config.exception.InvalidConfigException

sealed class BootstrapInvitationsConfig(
    configurationErrors: List<ConfigurationException>? = null
) : Config(configurationErrors)

data class EnabledBootstrapInvitationsConfig(
    val invitations: List<BootstrapInvitation>
) : BootstrapInvitationsConfig()

class DisabledBootstrapInvitationsConfig(
    configurationErrors: List<ConfigurationException>
) : BootstrapInvitationsConfig(configurationErrors)

fun BootstrapInvitationsConfig.orThrow(): EnabledBootstrapInvitationsConfig {
    return when (this) {
        is EnabledBootstrapInvitationsConfig -> this
        is DisabledBootstrapInvitationsConfig -> throw InvalidConfigException()
    }
}

data class BootstrapInvitation(
    val id: String,
    val audience: Audience,
    val urlTemplate: String?,
    /**
     * Claims to pre-assign to the user upon registration.
     * Keys are canonical claim IDs resolved against the claim configuration.
     */
    val claims: Map<String, String>?,
    /**
     * Canonical IDs of the [claims] the invitation locks. Empty where it locks none.
     */
    val lockedClaims: List<String>,
    val note: String?
)
