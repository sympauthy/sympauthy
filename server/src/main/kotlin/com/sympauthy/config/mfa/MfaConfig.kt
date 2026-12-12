package com.sympauthy.config.mfa

import com.sympauthy.config.Config
import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.config.exception.InvalidConfigException

sealed class MfaConfig(
    configurationErrors: List<ConfigurationException>? = null
) : Config(configurationErrors)

data class EnabledMfaConfig(
    /**
     * Whether TOTP is available as a second authentication factor.
     */
    val totp: Boolean,
    /**
     * How passkeys are created and used, or null where they are not available: neither as a second factor nor to
     * sign in with.
     */
    val passkey: PasskeyConfig?,
    /**
     * Whether MFA is required for all users.
     * When true and no method is enrolled, triggers enrollment.
     */
    val required: Boolean
) : MfaConfig() {
    /**
     * Where at least one MFA method is enabled.
     */
    val enabled: Boolean
        get() = totp || passkey != null
}

/**
 * How the passkeys of this server are created and used.
 */
data class PasskeyConfig(
    /**
     * The domain every passkey is created for, as a bare host name: a passkey is used only from a page on this domain
     * or under it.
     */
    val rpId: String
)

class DisabledMfaConfig(
    configurationErrors: List<ConfigurationException>
) : MfaConfig(configurationErrors)

fun MfaConfig.orThrow(): EnabledMfaConfig {
    return when (this) {
        is EnabledMfaConfig -> this
        is DisabledMfaConfig -> throw InvalidConfigException()
    }
}
