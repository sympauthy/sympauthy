package com.sympauthy.config.advanced

import com.sympauthy.config.advanced.AdvancedConfigurationProperties.Companion.ADVANCED_KEY
import com.sympauthy.config.advanced.QueueConfigurationProperties.Companion.QUEUE_KEY
import io.micronaut.context.annotation.ConfigurationProperties
import io.micronaut.core.annotation.Nullable

@ConfigurationProperties(QUEUE_KEY)
interface QueueConfigurationProperties {
    @get:Nullable
    val pollInterval: String?
    @get:Nullable
    val batchSize: String?
    @get:Nullable
    val shutdownGrace: String?

    companion object {
        const val QUEUE_KEY = "$ADVANCED_KEY.queue"
    }
}
