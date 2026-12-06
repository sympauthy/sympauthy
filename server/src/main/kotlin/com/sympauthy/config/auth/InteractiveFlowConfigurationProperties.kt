package com.sympauthy.config.auth

import com.sympauthy.config.auth.AuthConfigurationProperties.Companion.AUTH_KEY
import com.sympauthy.config.auth.InteractiveFlowConfigurationProperties.Companion.INTERACTIVE_FLOW_KEY
import io.micronaut.context.annotation.ConfigurationProperties
import io.micronaut.core.annotation.Nullable

@ConfigurationProperties(INTERACTIVE_FLOW_KEY)
interface InteractiveFlowConfigurationProperties {
    @get:Nullable
    val expiration: String?

    companion object {
        const val INTERACTIVE_FLOW_KEY = "$AUTH_KEY.interactive-flow"
    }
}
