package com.sympauthy.config.mfa

import com.sympauthy.config.mfa.MfaConfigurationProperties.Companion.MFA_KEY
import com.sympauthy.config.mfa.MfaPasskeyConfigurationProperties.Companion.MFA_PASSKEY_KEY
import io.micronaut.context.annotation.ConfigurationProperties
import io.micronaut.core.annotation.Nullable

@ConfigurationProperties(MFA_PASSKEY_KEY)
interface MfaPasskeyConfigurationProperties {
    @get:Nullable
    val enabled: String?

    @get:Nullable
    val rpId: String?

    companion object {
        const val MFA_PASSKEY_KEY = "$MFA_KEY.passkey"
    }
}
