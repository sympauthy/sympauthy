package com.sympauthy.config.auth

import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.WrittenConfigurationKeys
import com.sympauthy.config.auth.TokenConfigurationProperties.Companion.TOKEN_KEY
import com.sympauthy.config.claim.ClaimsConfig
import com.sympauthy.config.ssl.SslConfig
import io.micronaut.context.annotation.Factory
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Factory
class AuthConfigFactory(
    @Inject private val authParser: AuthConfigParser,
    @Inject private val authValidator: AuthConfigValidator,
    @Inject private val writtenConfigurationKeys: WrittenConfigurationKeys
) {

    @Singleton
    fun provideAuthConfig(
        properties: AuthConfigurationProperties,
        tokenProperties: TokenConfigurationProperties?,
        authorizationCodeProperties: AuthorizationCodeConfigurationProperties?,
        interactiveFlowProperties: InteractiveFlowConfigurationProperties?,
        grantProperties: GrantConfigurationProperties?,
        byPasswordProperties: ByPasswordConfigurationProperties?,
        uncheckedClaimsConfig: ClaimsConfig,
        uncheckedSslConfig: SslConfig
    ): AuthConfig {
        val ctx = ConfigParsingContext()
        val parsed = authParser.parse(
            ctx, properties, tokenProperties, authorizationCodeProperties, interactiveFlowProperties,
            grantProperties, byPasswordProperties
        )
        val config = authValidator.validate(
            ctx, parsed, uncheckedClaimsConfig, writtenConfigurationKeys.underDeploymentFiles("$TOKEN_KEY."),
            uncheckedSslConfig.termination
        )
        return config ?: DisabledAuthConfig(ctx.errors)
    }
}
