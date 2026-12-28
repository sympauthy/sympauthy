package com.sympauthy.config.urls

import com.sympauthy.config.urls.UrlsConfigurationProperties.Companion.URLS_KEY
import io.micronaut.context.annotation.ConfigurationProperties
import io.micronaut.core.annotation.Nullable

@ConfigurationProperties(URLS_KEY)
interface UrlsConfigurationProperties {
    @get:Nullable
    val root: String?

    companion object {
        const val URLS_KEY = "urls"
        const val ROOT_KEY = "$URLS_KEY.root"
    }
}
