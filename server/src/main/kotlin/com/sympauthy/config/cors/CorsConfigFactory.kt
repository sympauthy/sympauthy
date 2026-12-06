package com.sympauthy.config.cors

import com.sympauthy.config.ConfigParsingContext
import io.micronaut.context.annotation.Factory
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Factory
class CorsConfigFactory(
    @Inject private val corsParser: CorsConfigParser,
    @Inject private val corsValidator: CorsConfigValidator
) {

    @Singleton
    fun provideCorsConfig(
        properties: CorsConfigurationProperties
    ): CorsConfig {
        val ctx = ConfigParsingContext()
        val parsed = corsParser.parse(ctx, properties)
        corsValidator.validate(ctx, parsed)
        return if (ctx.hasErrors) DisabledCorsConfig(ctx.errors)
        else EnabledCorsConfig(allowedHeaders = parsed.allowedHeaders)
    }
}
