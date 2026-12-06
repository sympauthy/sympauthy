package com.sympauthy.config.auth

import com.sympauthy.config.auth.AuthConfigurationProperties.Companion.AUTH_KEY
import com.sympauthy.config.auth.ByPasswordConfigurationProperties.Companion.BY_PASSWORD_KEY
import io.micronaut.context.annotation.ConfigurationProperties
import io.micronaut.core.annotation.Nullable

@ConfigurationProperties(BY_PASSWORD_KEY)
interface ByPasswordConfigurationProperties {
    @get:Nullable
    val enabled: String?

    @get:Nullable
    val minLength: String?

    @get:Nullable
    val maxLength: String?

    companion object {
        const val BY_PASSWORD_KEY = "$AUTH_KEY.by-password"
    }
}
