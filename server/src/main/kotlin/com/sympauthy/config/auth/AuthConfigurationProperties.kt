package com.sympauthy.config.auth

import com.sympauthy.config.auth.AuthConfigurationProperties.Companion.AUTH_KEY
import io.micronaut.context.annotation.ConfigurationProperties
import io.micronaut.core.annotation.Nullable

@ConfigurationProperties(AUTH_KEY)
interface AuthConfigurationProperties {
    @get:Nullable
    val issuer: String?
    @get:Nullable
    val identifierClaims: List<String>?
    @get:Nullable
    val userMergingEnabled: String?

    companion object {
        const val AUTH_KEY = "auth"
        const val ISSUER_KEY = "$AUTH_KEY.issuer"
    }
}
