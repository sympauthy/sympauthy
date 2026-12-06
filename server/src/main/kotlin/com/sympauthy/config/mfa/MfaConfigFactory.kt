package com.sympauthy.config.mfa

import com.sympauthy.config.ConfigParsingContext
import io.micronaut.context.annotation.Factory
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Factory
class MfaConfigFactory(
    @Inject private val mfaParser: MfaConfigParser,
    @Inject private val mfaValidator: MfaConfigValidator
) {

    @Singleton
    fun provideMfaConfig(
        properties: MfaConfigurationProperties,
        totpProperties: MfaTotpConfigurationProperties
    ): MfaConfig {
        val ctx = ConfigParsingContext()
        val parsed = mfaParser.parse(ctx, properties, totpProperties)
        mfaValidator.validate(ctx, parsed)
        return if (ctx.hasErrors) DisabledMfaConfig(ctx.errors)
        else EnabledMfaConfig(required = parsed.required!!, totp = parsed.totpEnabled!!)
    }
}
