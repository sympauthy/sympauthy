package com.sympauthy.config.advanced

import com.sympauthy.config.advanced.AdvancedConfigurationProperties.Companion.ADVANCED_KEY
import com.sympauthy.config.advanced.ClientEventsConfigurationProperties.Companion.CLIENT_EVENTS_KEY
import io.micronaut.context.annotation.ConfigurationProperties
import io.micronaut.core.annotation.Nullable

@ConfigurationProperties(CLIENT_EVENTS_KEY)
interface ClientEventsConfigurationProperties {
    @get:Nullable
    val timeout: String?

    companion object {
        const val CLIENT_EVENTS_KEY = "$ADVANCED_KEY.client-events"
    }
}
