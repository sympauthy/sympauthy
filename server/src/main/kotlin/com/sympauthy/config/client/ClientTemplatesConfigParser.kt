package com.sympauthy.config.client

import com.sympauthy.business.client.AuthorizationWebhookOnFailure
import com.sympauthy.business.client.GrantType
import com.sympauthy.config.ConfigParser
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.client.ClientTemplateConfigurationProperties.Companion.TEMPLATES_CLIENTS_KEY
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.net.URI

data class ParsedClientTemplate(
    val id: String,
    val audienceId: String?,
    val isPublic: Boolean?,
    val allowedGrantTypes: Set<GrantType>?,
    val authorizationFlowId: String?,
    val allowedRedirectUris: List<String>?,
    val returnUri: String?,
    val allowedReturnUris: List<String>?,
    val allowedPostLogoutRedirectUris: List<String>?,
    val allowedScopes: List<String>?,
    val defaultScopes: List<String>?,
    val receivers: List<String>?,
    val authorizationWebhookOnFailure: AuthorizationWebhookOnFailure?
)

@Singleton
class ClientTemplatesConfigParser(
    @Inject private val parser: ConfigParser,
    @Inject private val fieldParser: ClientConfigFieldParser
) {
    fun parse(
        ctx: ConfigParsingContext,
        templatesList: List<ClientTemplateConfigurationProperties>,
        rootUri: URI
    ): List<ParsedClientTemplate> {
        return templatesList.map { properties ->
            parseTemplate(ctx, properties, rootUri)
        }
    }

    private fun parseTemplate(
        ctx: ConfigParsingContext,
        properties: ClientTemplateConfigurationProperties,
        rootUri: URI
    ): ParsedClientTemplate {
        val configKeyPrefix = "$TEMPLATES_CLIENTS_KEY.${properties.id}"

        val audienceId = ctx.parse {
            parser.getString(properties, "$configKeyPrefix.audience", ClientTemplateConfigurationProperties::audience)
        }

        val isPublic = ctx.parse {
            parser.getBoolean(properties, "$configKeyPrefix.public", ClientTemplateConfigurationProperties::public)
        }

        val allowedGrantTypes = fieldParser.parseGrantTypes(
            ctx, "$configKeyPrefix.allowed-grant-types", properties.allowedGrantTypes
        )

        val allowedRedirectUris = fieldParser.parseUris(
            ctx, "$configKeyPrefix.allowed-redirect-uris", properties.uris, properties.allowedRedirectUris,
            rootUri
        )

        val returnUri = fieldParser.parseUri(
            ctx, "$configKeyPrefix.return-uri", properties.uris, properties.returnUri, rootUri
        )

        val allowedReturnUris = fieldParser.parseUris(
            ctx, "$configKeyPrefix.allowed-return-uris", properties.uris, properties.allowedReturnUris, rootUri
        )

        val allowedPostLogoutRedirectUris = fieldParser.parseUris(
            ctx, "$configKeyPrefix.allowed-post-logout-redirect-uris", properties.uris,
            properties.allowedPostLogoutRedirectUris, rootUri
        )

        val authorizationWebhookOnFailure = fieldParser.parseOnFailure(
            ctx, "$configKeyPrefix.webhooks.authorization", properties.authorizationWebhook
        )

        return ParsedClientTemplate(
            id = properties.id,
            audienceId = audienceId,
            isPublic = isPublic,
            allowedGrantTypes = allowedGrantTypes,
            authorizationFlowId = properties.authorizationFlow,
            allowedRedirectUris = allowedRedirectUris,
            returnUri = returnUri,
            allowedReturnUris = allowedReturnUris,
            allowedPostLogoutRedirectUris = allowedPostLogoutRedirectUris,
            allowedScopes = properties.allowedScopes,
            defaultScopes = properties.defaultScopes,
            receivers = properties.receivers,
            authorizationWebhookOnFailure = authorizationWebhookOnFailure
        )
    }
}
