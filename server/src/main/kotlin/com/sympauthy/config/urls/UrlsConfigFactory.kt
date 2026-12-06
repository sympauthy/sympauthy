package com.sympauthy.config.urls

import com.sympauthy.config.ConfigParsingContext
import io.micronaut.context.annotation.Factory
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Factory
class UrlsConfigFactory(
    @Inject private val urlsParser: UrlsConfigParser,
    @Inject private val urlsValidator: UrlsConfigValidator
) {

    @Singleton
    fun provideUrlsConfig(
        properties: UrlsConfigurationProperties
    ): UrlsConfig {
        val ctx = ConfigParsingContext()
        val parsed = urlsParser.parse(ctx, properties)
        urlsValidator.validate(ctx, parsed)
        return if (ctx.hasErrors) DisabledUrlsConfig(ctx.errors)
        else EnabledUrlsConfig(root = parsed.root!!)
    }
}
