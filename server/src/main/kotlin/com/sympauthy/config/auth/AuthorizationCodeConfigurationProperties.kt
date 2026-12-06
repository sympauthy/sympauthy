package com.sympauthy.config.auth

import com.sympauthy.config.auth.AuthConfigurationProperties.Companion.AUTH_KEY
import com.sympauthy.config.auth.AuthorizationCodeConfigurationProperties.Companion.AUTHORIZATION_CODE_KEY
import io.micronaut.context.annotation.ConfigurationProperties
import io.micronaut.core.annotation.Nullable

@ConfigurationProperties(AUTHORIZATION_CODE_KEY)
interface AuthorizationCodeConfigurationProperties {
    @get:Nullable
    val expiration: String?

    companion object {
        const val AUTHORIZATION_CODE_KEY = "$AUTH_KEY.authorization-code"
    }
}
