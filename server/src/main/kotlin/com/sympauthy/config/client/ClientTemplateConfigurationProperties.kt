package com.sympauthy.config.client

import io.micronaut.context.annotation.ConfigurationProperties
import io.micronaut.context.annotation.EachProperty
import io.micronaut.context.annotation.Parameter

/**
 * Configuration of a client template that defines default values for client applications.
 *
 * Templates named "default" are automatically applied to all clients that do not specify an explicit template.
 * Custom templates can be referenced by name via the `template` property on a client.
 */
@EachProperty(ClientTemplateConfigurationProperties.TEMPLATES_CLIENTS_KEY)
class ClientTemplateConfigurationProperties(
    @param:Parameter val id: String
) {
    var audience: String? = null
    var public: String? = null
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
        const val TEMPLATES_CLIENTS_KEY = "templates.clients"

        /**
         * Name of the default client template that is automatically applied to all clients
         * that do not specify an explicit template.
         */
        const val DEFAULT = "default"
    }
}
