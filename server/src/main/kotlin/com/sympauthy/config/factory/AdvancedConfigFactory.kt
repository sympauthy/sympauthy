package com.sympauthy.config.factory

import com.sympauthy.business.key.model.CryptoKeysGenerationStrategy
import com.sympauthy.business.securitycontext.edge.model.GeoProvider
import com.sympauthy.business.securitycontext.edge.model.IpProvider
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.PublishedImplementationReader
import com.sympauthy.config.model.AdvancedConfig
import com.sympauthy.config.model.DisabledAdvancedConfig
import com.sympauthy.config.parsing.AdvancedConfigParser
import com.sympauthy.config.properties.AdvancedConfigurationProperties
import com.sympauthy.config.properties.AuthorizationWebhookConfigurationProperties
import com.sympauthy.config.properties.AuthorizationWebhooksCircuitBreakerConfigurationProperties
import com.sympauthy.config.properties.DatabaseCircuitBreakerConfigurationProperties
import com.sympauthy.config.properties.HashConfigurationProperties
import com.sympauthy.config.properties.InvitationConfigurationProperties
import com.sympauthy.config.properties.InvitationHashConfigurationProperties
import com.sympauthy.config.properties.JwtConfigurationProperties
import com.sympauthy.config.properties.PaginationConfigurationProperties
import com.sympauthy.config.properties.ProvidersCircuitBreakerConfigurationProperties
import com.sympauthy.config.properties.QueueConfigurationProperties
import com.sympauthy.config.properties.QueueRetryConfigurationProperties
import com.sympauthy.config.properties.SecurityContextConfigurationProperties
import com.sympauthy.config.properties.SecurityContextGeoConfigurationProperties
import com.sympauthy.config.properties.SecurityContextGeoHeadersConfigurationProperties
import com.sympauthy.config.properties.SecurityContextIpConfigurationProperties
import com.sympauthy.config.properties.ValidationCodeConfigurationProperties
import com.sympauthy.config.validation.AdvancedConfigValidator
import io.micronaut.context.annotation.Factory
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Factory
class AdvancedConfigFactory(
    @Inject private val advancedParser: AdvancedConfigParser,
    @Inject private val advancedValidator: AdvancedConfigValidator,
    @Inject private val publishedImplementationReader: PublishedImplementationReader
) {

    @Singleton
    fun provideConfig(
        properties: AdvancedConfigurationProperties,
        jwtProperties: JwtConfigurationProperties,
        hashProperties: HashConfigurationProperties,
        invitationProperties: InvitationConfigurationProperties,
        invitationHashProperties: InvitationHashConfigurationProperties,
        validationCodeProperties: ValidationCodeConfigurationProperties,
        authorizationWebhookProperties: AuthorizationWebhookConfigurationProperties,
        paginationProperties: PaginationConfigurationProperties,
        securityContextProperties: SecurityContextConfigurationProperties,
        securityContextIpProperties: SecurityContextIpConfigurationProperties,
        securityContextGeoProperties: SecurityContextGeoConfigurationProperties,
        securityContextGeoHeadersProperties: SecurityContextGeoHeadersConfigurationProperties,
        queueProperties: QueueConfigurationProperties,
        queueRetryProperties: QueueRetryConfigurationProperties,
        databaseCircuitBreakerProperties: DatabaseCircuitBreakerConfigurationProperties,
        providersCircuitBreakerProperties: ProvidersCircuitBreakerConfigurationProperties,
        authorizationWebhooksCircuitBreakerProperties: AuthorizationWebhooksCircuitBreakerConfigurationProperties,
    ): AdvancedConfig {
        val ctx = ConfigParsingContext()
        val parsed = advancedParser.parse(
            ctx, properties, publishedImplementationReader.read(CryptoKeysGenerationStrategy::class),
            jwtProperties, hashProperties,
            invitationProperties, invitationHashProperties,
            validationCodeProperties, authorizationWebhookProperties, paginationProperties,
            securityContextProperties,
            securityContextIpProperties, securityContextGeoProperties, securityContextGeoHeadersProperties,
            publishedImplementationReader.read(IpProvider::class),
            publishedImplementationReader.read(GeoProvider::class),
            queueProperties, queueRetryProperties,
            databaseCircuitBreakerProperties, providersCircuitBreakerProperties,
            authorizationWebhooksCircuitBreakerProperties
        )
        val config = advancedValidator.validate(ctx, parsed)
        return config ?: DisabledAdvancedConfig(ctx.errors)
    }
}
