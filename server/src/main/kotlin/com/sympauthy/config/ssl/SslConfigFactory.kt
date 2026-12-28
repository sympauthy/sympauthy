package com.sympauthy.config.ssl

import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.WrittenConfigurationKeys
import com.sympauthy.config.ssl.SslConfigurationProperties.Companion.SSL_KEY
import io.micronaut.context.annotation.Factory
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Factory
class SslConfigFactory(
    @Inject private val sslParser: SslConfigParser,
    @Inject private val sslValidator: SslConfigValidator,
    @Inject private val writtenConfigurationKeys: WrittenConfigurationKeys
) {

    @Singleton
    fun provideSslConfig(
        properties: SslConfigurationProperties
    ): SslConfig {
        val ctx = ConfigParsingContext()
        val parsed = sslParser.parse(ctx, properties)
        val pair = sslValidator.validate(ctx, parsed, writtenConfigurationKeys.underDeploymentFiles("$SSL_KEY."))
        val termination = parsed.termination ?: TlsTermination.SERVER
        return when {
            ctx.hasErrors -> DisabledSslConfig(ctx.errors, termination = termination, certificatePair = pair)
            termination != TlsTermination.SERVER -> EnabledSslConfig(termination, https = null)
            else -> EnabledSslConfig(
                termination,
                HttpsConfig(
                    certificatePath = parsed.certificatePath!!,
                    keyPath = parsed.keyPath!!,
                    refreshInterval = parsed.refreshInterval!!,
                    certificatePair = pair!!
                )
            )
        }
    }
}
