package com.sympauthy.config.features

import com.sympauthy.config.ConfigParsingContext
import io.micronaut.context.annotation.Factory
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Factory
class FeaturesConfigFactory(
    @Inject private val featuresParser: FeaturesConfigParser,
    @Inject private val featuresValidator: FeaturesConfigValidator
) {

    @Singleton
    fun providesFeature(
        propertiesList: FeaturesConfigurationProperties
    ): FeaturesConfig {
        val ctx = ConfigParsingContext()
        val parsed = featuresParser.parse(ctx, propertiesList)
        featuresValidator.validate(ctx, parsed)
        return if (ctx.hasErrors) DisabledFeaturesConfig(ctx.errors)
        else EnabledFeaturesConfig(
            allowAccessToClientWithoutScope = parsed.allowAccessToClientWithoutScope!!,
            emailValidation = parsed.emailValidation!!,
            grantUnhandledScopes = parsed.grantUnhandledScopes!!,
            printDetailsInError = parsed.printDetailsInError!!
        )
    }
}
