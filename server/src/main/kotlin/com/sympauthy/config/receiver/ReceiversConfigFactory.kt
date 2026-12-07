package com.sympauthy.config.receiver

import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.urls.UrlsConfig
import com.sympauthy.config.urls.getOrNull
import io.micronaut.context.annotation.Factory
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Factory
class ReceiversConfigFactory(
    @Inject private val receiversParser: ReceiversConfigParser,
    @Inject private val receiversValidator: ReceiversConfigValidator,
    @Inject private val uncheckedUrlsConfig: UrlsConfig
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
        val receivers = receiversValidator.validate(ctx, parsed)
        return if (ctx.hasErrors) DisabledReceiversConfig(ctx.errors)
        else EnabledReceiversConfig(receivers)
    }
}
