package com.sympauthy.config.cors

import com.sympauthy.config.cors.CorsConfigurationProperties.Companion.CORS_KEY
import io.micronaut.context.annotation.ConfigurationProperties
import io.micronaut.core.annotation.Nullable

@ConfigurationProperties(CORS_KEY)
interface CorsConfigurationProperties {
    /**
     * Additional header names browsers are allowed to send on cross-origin requests, on top of the headers
     * the application cannot work without.
     *
     * See com.sympauthy.platform.cors.CorsPreflightHeaders.MANDATORY_ALLOWED_HEADERS for the headers that are
     * always allowed, whatever this list contains.
     */
    @get:Nullable
    val allowedHeaders: List<String>?

    companion object {
        const val CORS_KEY = "cors"
    }
}
