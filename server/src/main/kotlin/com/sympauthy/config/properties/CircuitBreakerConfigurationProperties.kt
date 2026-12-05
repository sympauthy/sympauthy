package com.sympauthy.config.properties

import com.sympauthy.config.properties.AdvancedConfigurationProperties.Companion.ADVANCED_KEY
import com.sympauthy.config.properties.CircuitBreakerConfigurationProperties.Companion.AUTHORIZATION_WEBHOOKS_CIRCUIT_BREAKER_KEY
import com.sympauthy.config.properties.CircuitBreakerConfigurationProperties.Companion.DATABASE_CIRCUIT_BREAKER_KEY
import com.sympauthy.config.properties.CircuitBreakerConfigurationProperties.Companion.PROVIDERS_CIRCUIT_BREAKER_KEY
import io.micronaut.context.annotation.ConfigurationProperties
import io.micronaut.core.annotation.Nullable

/**
 * The keys of one kind of circuit breaker. Each kind is a domain of its own rather than an entry of a map, so that
 * an id other than the kinds that exist binds to nothing and is refused as an unknown key.
 */
interface CircuitBreakerConfigurationProperties {
    @get:Nullable
    val failureThreshold: String?

    @get:Nullable
    val openDuration: String?

    companion object {
        const val CIRCUIT_BREAKERS_KEY = "$ADVANCED_KEY.circuit-breakers"
        const val DATABASE_CIRCUIT_BREAKER_KEY = "$CIRCUIT_BREAKERS_KEY.database"
        const val PROVIDERS_CIRCUIT_BREAKER_KEY = "$CIRCUIT_BREAKERS_KEY.providers"
        const val AUTHORIZATION_WEBHOOKS_CIRCUIT_BREAKER_KEY = "$CIRCUIT_BREAKERS_KEY.authorization-webhooks"
    }
}

@ConfigurationProperties(DATABASE_CIRCUIT_BREAKER_KEY)
interface DatabaseCircuitBreakerConfigurationProperties : CircuitBreakerConfigurationProperties

@ConfigurationProperties(PROVIDERS_CIRCUIT_BREAKER_KEY)
interface ProvidersCircuitBreakerConfigurationProperties : CircuitBreakerConfigurationProperties

@ConfigurationProperties(AUTHORIZATION_WEBHOOKS_CIRCUIT_BREAKER_KEY)
interface AuthorizationWebhooksCircuitBreakerConfigurationProperties : CircuitBreakerConfigurationProperties
