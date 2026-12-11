package com.sympauthy.config.receiver

import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.auth.AuthConfig
import com.sympauthy.config.auth.EnabledAuthConfig
import com.sympauthy.config.urls.UrlsConfig
import com.sympauthy.config.urls.getOrNull
import io.micronaut.context.annotation.Factory
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Factory
class ReceiversConfigFactory(
    @Inject private val receiversParser: ReceiversConfigParser,
    @Inject private val receiversValidator: ReceiversConfigValidator,
    @Inject private val uncheckedUrlsConfig: UrlsConfig,
    @Inject private val uncheckedAuthConfig: AuthConfig
) {

    @Singleton
    fun provideReceivers(
        propertiesList: List<ReceiverConfigurationProperties>
    ): ReceiversConfig {
        // A receiver's URL may be written against the deployment's root URL, which cannot be resolved from a
        // configuration that did not build.
        val rootUri = uncheckedUrlsConfig.getOrNull()?.root ?: return DisabledReceiversConfig(emptyList())

        val ctx = ConfigParsingContext()
        val parsed = receiversParser.parse(ctx, propertiesList, rootUri)
        // An issuer that could not be read is refused under `auth`, and holds no receiver to it here.
        val issuer = (uncheckedAuthConfig as? EnabledAuthConfig)?.issuer
        val receivers = receiversValidator.validate(ctx, parsed, issuer, rootUri)
        return if (ctx.hasErrors) DisabledReceiversConfig(ctx.errors)
        else EnabledReceiversConfig(receivers)
    }
}
