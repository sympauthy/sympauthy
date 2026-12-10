package com.sympauthy.config.advanced

import com.sympauthy.business.key.CryptoKeysGenerationStrategy
import com.sympauthy.business.securitycontext.edge.GeoProvider
import com.sympauthy.business.securitycontext.edge.IpProvider
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.PublishedImplementationReader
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
        clientEventsProperties: ClientEventsConfigurationProperties,
        paginationProperties: PaginationConfigurationProperties,
        securityContextProperties: SecurityContextConfigurationProperties,
        securityContextIpProperties: SecurityContextIpConfigurationProperties,
        securityContextGeoProperties: SecurityContextGeoConfigurationProperties,
        securityContextGeoHeadersProperties: SecurityContextGeoHeadersConfigurationProperties,
        queueProperties: QueueConfigurationProperties,
        queueRetryProperties: QueueRetryConfigurationProperties,
        databaseCircuitBreakerProperties: DatabaseCircuitBreakerConfigurationProperties,
        providersCircuitBreakerProperties: ProvidersCircuitBreakerConfigurationProperties,
        receiversCircuitBreakerProperties: ReceiversCircuitBreakerConfigurationProperties,
    ): AdvancedConfig {
        val ctx = ConfigParsingContext()
        val parsed = advancedParser.parse(
            ctx, properties, publishedImplementationReader.read(CryptoKeysGenerationStrategy::class),
            jwtProperties, hashProperties,
            invitationProperties, invitationHashProperties,
            validationCodeProperties, authorizationWebhookProperties, clientEventsProperties, paginationProperties,
            securityContextProperties,
            securityContextIpProperties, securityContextGeoProperties, securityContextGeoHeadersProperties,
            publishedImplementationReader.read(IpProvider::class),
            publishedImplementationReader.read(GeoProvider::class),
            queueProperties, queueRetryProperties,
            databaseCircuitBreakerProperties, providersCircuitBreakerProperties,
            receiversCircuitBreakerProperties
        )
        val config = advancedValidator.validate(ctx, parsed)
        return config ?: DisabledAdvancedConfig(ctx.errors)
    }
}
