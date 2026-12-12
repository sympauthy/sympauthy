package com.sympauthy.config.mfa

import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.config.mfa.MfaConfigurationProperties.Companion.MFA_KEY
import com.sympauthy.config.mfa.MfaPasskeyConfigurationProperties.Companion.MFA_PASSKEY_KEY
import jakarta.inject.Singleton
import java.net.URI

@Singleton
class MfaConfigValidator {

    /**
     * Check [parsed], and return the passkey configuration it comes to, or null where passkeys are not enabled or
     * their configuration is refused.
     *
     * [rootUri] is `urls.root`, whose host passkeys are created for where `mfa.passkey.rp-id` is not written, or null
     * where it is not configured.
     */
    fun validate(
        ctx: ConfigParsingContext,
        parsed: ParsedMfaConfig,
        rootUri: URI?
    ): PasskeyConfig? {
        if (parsed.required == true && parsed.totpEnabled == false && parsed.passkeyEnabled == false) {
            ctx.addError(
                configExceptionOf("$MFA_KEY.required", "config.mfa.method.missing_when_required")
            )
        }
        if (parsed.passkeyEnabled != true) {
            if (parsed.passkeyRpId != null) {
                ctx.addError(configExceptionOf("$MFA_PASSKEY_KEY.rp-id", "config.mfa.passkey.rp_id.unnecessary"))
            }
            return null
        }
        val rpId = parsed.passkeyRpId ?: rootUri?.host?.lowercase() ?: return null
        if (!HOST_NAME.matches(rpId)) {
            ctx.addError(
                configExceptionOf("$MFA_PASSKEY_KEY.rp-id", "config.mfa.passkey.rp_id.invalid", "rpId" to rpId)
            )
            return null
        }
        return PasskeyConfig(rpId = rpId)
    }

    private companion object {
        /**
         * A host name: dot-separated labels of letters, digits and dashes, none starting or ending with a dash.
         */
        val HOST_NAME = Regex("^(?=.{1,253}$)[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)*$")
    }
}
