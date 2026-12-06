package com.sympauthy.config.advanced

import com.sympauthy.config.advanced.AdvancedConfigurationProperties.Companion.ADVANCED_KEY
import io.micronaut.context.annotation.ConfigurationProperties
import io.micronaut.core.annotation.Nullable

@ConfigurationProperties(ADVANCED_KEY)
interface AdvancedConfigurationProperties {
    @get:Nullable
    val keysGenerationStrategy: String?

    companion object {
        const val ADVANCED_KEY = "advanced"
    }
}
