package com.sympauthy.config.advanced

import com.sympauthy.config.advanced.AdvancedConfigurationProperties.Companion.ADVANCED_KEY
import com.sympauthy.config.advanced.JwtConfigurationProperties.Companion.JWT_KEY
import io.micronaut.context.annotation.ConfigurationProperties
import io.micronaut.core.annotation.Nullable

@ConfigurationProperties(JWT_KEY)
interface JwtConfigurationProperties {
    @get:Nullable
    val publicAlg: String?
    @get:Nullable
    val accessAlg: String?
    @get:Nullable
    val privateAlg: String?

    companion object {
        const val JWT_KEY = "$ADVANCED_KEY.jwt"
    }
}
