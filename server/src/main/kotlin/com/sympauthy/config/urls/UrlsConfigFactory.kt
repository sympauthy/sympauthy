package com.sympauthy.config.urls

import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.ssl.SslConfig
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
        properties: UrlsConfigurationProperties,
        uncheckedSslConfig: SslConfig
    ): UrlsConfig {
        val ctx = ConfigParsingContext()
        val parsed = urlsParser.parse(ctx, properties)
        urlsValidator.validate(ctx, parsed, uncheckedSslConfig.termination)
        return if (ctx.hasErrors) DisabledUrlsConfig(ctx.errors, root = parsed.root)
        else EnabledUrlsConfig(root = parsed.root!!)
    }
}
