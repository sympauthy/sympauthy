package com.sympauthy.config.client

import com.sympauthy.config.client.ClientConfigurationProperties.Companion.CLIENTS_KEY
import io.micronaut.context.annotation.ConfigurationProperties
import io.micronaut.context.annotation.EachProperty
import io.micronaut.context.annotation.Parameter

/**
 * Configuration of a client application that will authenticate its users.
 */
@EachProperty(CLIENTS_KEY)
class ClientConfigurationProperties(
    @param:Parameter val id: String
) {
    var template: String? = null
    var displayName: String? = null
    var kind: String? = null
    var audience: String? = null
    var public: String? = null
    var secret: String? = null
    var authorizationFlow: String? = null
    var uris: Map<String, String>? = null
    var allowedGrantTypes: List<String>? = null
    var allowedRedirectUris: List<String>? = null
    var returnUri: String? = null
    var allowedReturnUris: List<String>? = null
    var allowedPostLogoutRedirectUris: List<String>? = null
    var allowedScopes: List<String>? = null
    var defaultScopes: List<String>? = null
    var receivers: List<String>? = null
    var authorizationWebhook: AuthorizationWebhookConfig? = null

    @ConfigurationProperties("webhooks.authorization")
    interface AuthorizationWebhookConfig : ClientAuthorizationWebhookProperties

    companion object {
        const val CLIENTS_KEY = "clients"
    }
}
