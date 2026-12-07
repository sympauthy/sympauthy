package com.sympauthy.config.receiver

import com.sympauthy.config.receiver.ReceiverConfigurationProperties.Companion.RECEIVERS_KEY
import io.micronaut.context.annotation.EachProperty
import io.micronaut.context.annotation.Parameter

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

    companion object {
        const val RECEIVERS_KEY = "receivers"
    }
}
