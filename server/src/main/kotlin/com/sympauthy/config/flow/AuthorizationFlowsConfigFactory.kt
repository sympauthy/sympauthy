package com.sympauthy.config.flow

import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.mfa.EnabledMfaConfig
import com.sympauthy.config.mfa.MfaConfig
import com.sympauthy.config.urls.UrlsConfig
import com.sympauthy.config.urls.getOrNull
import io.micronaut.context.annotation.Factory
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Factory
class AuthorizationFlowsConfigFactory(
    @Inject private val flowsParser: AuthorizationFlowsConfigParser,
    @Inject private val flowsValidator: AuthorizationFlowsConfigValidator,
    @Inject private val uncheckedUrlsConfig: UrlsConfig,
    @Inject private val uncheckedMfaConfig: MfaConfig
) {

    @Singleton
    fun provideAuthorizationFlows(
        propertiesList: List<AuthorizationFlowConfigurationProperties>
    ): AuthorizationFlowsConfig {
        val rootUri = uncheckedUrlsConfig.getOrNull()?.root
            ?: return DisabledAuthorizationFlowsConfig(emptyList())

        val ctx = ConfigParsingContext()
        val parsed = flowsParser.parse(ctx, propertiesList)
        val totpMfaEnabled = (uncheckedMfaConfig as? EnabledMfaConfig)?.totp == true
        val flows = flowsValidator.validate(ctx, parsed, rootUri, totpMfaEnabled)
        return if (ctx.hasErrors) DisabledAuthorizationFlowsConfig(ctx.errors)
        else EnabledAuthorizationFlowsConfig(flowsValidator.bundledFlow(rootUri), flows)
    }
}
