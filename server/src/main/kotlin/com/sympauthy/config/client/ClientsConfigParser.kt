package com.sympauthy.config.client

import com.sympauthy.business.client.AuthorizationWebhookOnFailure
import com.sympauthy.business.client.ClientKind
import com.sympauthy.business.client.GrantType
import com.sympauthy.config.ConfigParser
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.client.ClientConfigurationProperties.Companion.CLIENTS_KEY
import com.sympauthy.config.client.ClientTemplateConfigurationProperties.Companion.DEFAULT
import com.sympauthy.config.exception.configExceptionOf
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.net.URI

data class ParsedClient(
    val id: String,
    val displayName: String?,
    /** Null where the client states none, which has already been refused. */
    val kind: ClientKind?,
    val audienceId: String?,
    val isPublic: Boolean,
    val secret: String?,
    val template: ClientTemplate?,
    /**
     * Whether the client names a template that could not be resolved, so that what it would have inherited is
     * unknown rather than empty.
     */
    val hasUnresolvedTemplate: Boolean,
    val allowedGrantTypes: Set<GrantType>?,
    val authorizationFlowId: String?,
    val allowedRedirectUris: List<String>?,
    /** Whether [allowedRedirectUris] was explicitly set on the client (vs inherited from template). */
    val hasExplicitRedirectUris: Boolean,
    val returnUri: String?,
    val allowedReturnUris: List<String>?,
    val allowedPostLogoutRedirectUris: List<String>?,
    /** Whether [allowedPostLogoutRedirectUris] was explicitly set on the client (vs inherited from template). */
    val hasExplicitPostLogoutRedirectUris: Boolean,
    val allowedScopes: List<String>?,
    val defaultScopes: List<String>?,
    /** The receivers written on the client: null where it writes no list and inherits its template's. */
    val receivers: List<String>?,
    /** The `on-failure` policy written on the client: null where it writes none and inherits its template's. */
    val authorizationWebhookOnFailure: AuthorizationWebhookOnFailure?
)

@Singleton
class ClientsConfigParser(
    @Inject private val parser: ConfigParser,
    @Inject private val fieldParser: ClientConfigFieldParser
) {
    fun parse(
        ctx: ConfigParsingContext,
        propertiesList: List<ClientConfigurationProperties>,
        templates: Map<String, ClientTemplate>,
        rootUri: URI
    ): List<ParsedClient> {
        return propertiesList.map { properties ->
            parseClient(ctx, properties, templates, rootUri)
        }
    }

    private fun parseClient(
        ctx: ConfigParsingContext,
        properties: ClientConfigurationProperties,
        templates: Map<String, ClientTemplate>,
        rootUri: URI
    ): ParsedClient {
        val template = resolveTemplate(ctx, properties, templates)
        val configKeyPrefix = "$CLIENTS_KEY.${properties.id}"

        val isPublic = ctx.parse {
            parser.getBoolean(properties, "$configKeyPrefix.public", ClientConfigurationProperties::public)
        } ?: template?.public ?: false

        // Read off the client alone: a template is shared by several clients, and one name for all of
        // them would name none of them.
        val displayName = ctx.parse {
            parser.getString(properties, "$configKeyPrefix.display-name", ClientConfigurationProperties::displayName)
        }

        // Read off the client alone and required, as the display name is read off it alone: a template shared by
        // several clients would make it a default again, and the kind decides who shares the person's consent.
        val kind = ctx.parse {
            parser.getEnumOrThrow<ClientConfigurationProperties, ClientKind>(
                properties, "$configKeyPrefix.kind", ClientConfigurationProperties::kind
            )
        }

        val secret = ctx.parse {
            parser.getString(properties, "$configKeyPrefix.secret", ClientConfigurationProperties::secret)
        }

        val audienceId = properties.audience ?: template?.audienceId

        val allowedGrantTypes = if (properties.allowedGrantTypes != null) {
            fieldParser.parseGrantTypes(ctx, "$configKeyPrefix.allowed-grant-types", properties.allowedGrantTypes)
        } else {
            template?.allowedGrantTypes
        }

        val allowedRedirectUris = if (properties.allowedRedirectUris != null) {
            fieldParser.parseUris(
                ctx, "$configKeyPrefix.allowed-redirect-uris", properties.uris, properties.allowedRedirectUris,
                rootUri
            )
        } else {
            template?.allowedRedirectUris
        }

        val returnUri = if (properties.returnUri != null) {
            fieldParser.parseUri(ctx, "$configKeyPrefix.return-uri", properties.uris, properties.returnUri, rootUri)
        } else {
            template?.returnUri
        }

        val allowedReturnUris = if (properties.allowedReturnUris != null) {
            fieldParser.parseUris(
                ctx, "$configKeyPrefix.allowed-return-uris", properties.uris, properties.allowedReturnUris,
                rootUri
            )
        } else {
            template?.allowedReturnUris
        }

        val allowedPostLogoutRedirectUris = if (properties.allowedPostLogoutRedirectUris != null) {
            fieldParser.parseUris(
                ctx, "$configKeyPrefix.allowed-post-logout-redirect-uris", properties.uris,
                properties.allowedPostLogoutRedirectUris, rootUri
            )
        } else {
            template?.allowedPostLogoutRedirectUris
        }

        val authorizationWebhookOnFailure = fieldParser.parseOnFailure(
            ctx, "$configKeyPrefix.webhooks.authorization", properties.authorizationWebhook
        )

        return ParsedClient(
            id = properties.id,
            displayName = displayName,
            kind = kind,
            audienceId = audienceId,
            isPublic = isPublic,
            secret = secret,
            template = template,
            hasUnresolvedTemplate = properties.template != null && template == null,
            allowedGrantTypes = allowedGrantTypes,
            authorizationFlowId = properties.authorizationFlow,
            allowedRedirectUris = allowedRedirectUris,
            hasExplicitRedirectUris = properties.allowedRedirectUris != null,
            returnUri = returnUri,
            allowedReturnUris = allowedReturnUris,
            allowedPostLogoutRedirectUris = allowedPostLogoutRedirectUris,
            hasExplicitPostLogoutRedirectUris = properties.allowedPostLogoutRedirectUris != null,
            allowedScopes = properties.allowedScopes,
            defaultScopes = properties.defaultScopes,
            receivers = properties.receivers,
            authorizationWebhookOnFailure = authorizationWebhookOnFailure
        )
    }

    private fun resolveTemplate(
        ctx: ConfigParsingContext,
        properties: ClientConfigurationProperties,
        templates: Map<String, ClientTemplate>
    ): ClientTemplate? {
        val templateName = properties.template
        if (templateName != null) {
            if (templateName == DEFAULT) {
                ctx.addError(
                    configExceptionOf(
                        "$CLIENTS_KEY.${properties.id}.template",
                        "config.client.template.cannot_reference_default"
                    )
                )
                return null
            }
            val template = templates[templateName]
            if (template == null) {
                ctx.addError(
                    configExceptionOf(
                        "$CLIENTS_KEY.${properties.id}.template",
                        "config.client.template.not_found",
                        "template" to templateName,
                        "client" to properties.id,
                        "availableTemplates" to templates.keys.filter { it != DEFAULT }.joinToString(", ")
                    )
                )
                return null
            }
            return template
        }
        return templates[DEFAULT]
    }
}
