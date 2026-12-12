package com.sympauthy.config.mfa

import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.urls.UrlsConfig
import com.sympauthy.config.urls.getOrNull
import io.micronaut.context.annotation.Factory
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Factory
class MfaConfigFactory(
    @Inject private val mfaParser: MfaConfigParser,
    @Inject private val mfaValidator: MfaConfigValidator,
    @Inject private val uncheckedUrlsConfig: UrlsConfig
) {

    @Singleton
    fun provideMfaConfig(
        properties: MfaConfigurationProperties,
        totpProperties: MfaTotpConfigurationProperties,
        passkeyProperties: MfaPasskeyConfigurationProperties
    ): MfaConfig {
        val ctx = ConfigParsingContext()
        val parsed = mfaParser.parse(ctx, properties, totpProperties, passkeyProperties)
        val passkey = mfaValidator.validate(ctx, parsed, uncheckedUrlsConfig.getOrNull()?.root)
        return if (ctx.hasErrors) DisabledMfaConfig(ctx.errors)
        else EnabledMfaConfig(required = parsed.required!!, totp = parsed.totpEnabled!!, passkey = passkey)
    }
}
