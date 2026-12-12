package com.sympauthy.config.mfa

import com.sympauthy.config.ConfigParser
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.mfa.MfaConfigurationProperties.Companion.MFA_KEY
import com.sympauthy.config.mfa.MfaPasskeyConfigurationProperties.Companion.MFA_PASSKEY_KEY
import com.sympauthy.config.mfa.MfaTotpConfigurationProperties.Companion.MFA_TOTP_KEY
import jakarta.inject.Singleton

data class ParsedMfaConfig(
    val required: Boolean?,
    val totpEnabled: Boolean?,
    val passkeyEnabled: Boolean?,
    /**
     * The `mfa.passkey.rp-id` written, lowercased since a host name is compared ignoring case, or null where none was.
     */
    val passkeyRpId: String?
)

@Singleton
class MfaConfigParser(
    private val parser: ConfigParser
) {
    fun parse(
        ctx: ConfigParsingContext,
        properties: MfaConfigurationProperties,
        totpProperties: MfaTotpConfigurationProperties,
        passkeyProperties: MfaPasskeyConfigurationProperties
    ): ParsedMfaConfig {
        val required = ctx.parse {
            parser.getBooleanOrThrow(properties, "$MFA_KEY.required", MfaConfigurationProperties::required)
        }
        val totpEnabled = ctx.parse {
            parser.getBooleanOrThrow(totpProperties, "$MFA_TOTP_KEY.enabled", MfaTotpConfigurationProperties::enabled)
        }
        val passkeyEnabled = ctx.parse {
            parser.getBooleanOrThrow(
                passkeyProperties, "$MFA_PASSKEY_KEY.enabled", MfaPasskeyConfigurationProperties::enabled
            )
        }
        val passkeyRpId = ctx.parse {
            parser.getString(passkeyProperties, "$MFA_PASSKEY_KEY.rp-id", MfaPasskeyConfigurationProperties::rpId)
        }?.lowercase()
        return ParsedMfaConfig(
            required = required,
            totpEnabled = totpEnabled,
            passkeyEnabled = passkeyEnabled,
            passkeyRpId = passkeyRpId
        )
    }
}
