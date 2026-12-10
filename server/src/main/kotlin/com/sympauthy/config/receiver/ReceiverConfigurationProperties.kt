package com.sympauthy.config.receiver

import com.sympauthy.config.receiver.ReceiverConfigurationProperties.Companion.RECEIVERS_KEY
import io.micronaut.context.annotation.ConfigurationProperties
import io.micronaut.context.annotation.EachProperty
import io.micronaut.context.annotation.Parameter
import io.micronaut.core.annotation.Nullable

/**
 * Configuration of a server of the deployment's that receives callbacks about the clients referencing it.
 */
@EachProperty(RECEIVERS_KEY)
class ReceiverConfigurationProperties(
    @param:Parameter val id: String
) {
    var url: String? = null
    var secret: String? = null
    var callbacks: List<String>? = null
    var backchannelLogout: BackchannelLogoutConfig? = null

    @ConfigurationProperties("backchannel-logout")
    interface BackchannelLogoutConfig {
        @get:Nullable
        val uri: String?
    }

    companion object {
        const val RECEIVERS_KEY = "receivers"
    }
}
