package com.sympauthy.config.client

import com.sympauthy.business.flow.AuthorizationFlow
import com.sympauthy.business.receiver.Receiver
import com.sympauthy.business.scope.EnabledScope
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.client.ClientTemplateConfigurationProperties.Companion.TEMPLATES_CLIENTS_KEY
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Singleton
class ClientTemplatesConfigValidator(
    @Inject private val fieldValidator: ClientConfigFieldValidator
) {

    fun validate(
        ctx: ConfigParsingContext,
        parsed: List<ParsedClientTemplate>,
        scopesById: Map<String, EnabledScope>,
        flowsById: Map<String, AuthorizationFlow>,
        receiversById: Map<String, Receiver>
    ): Map<String, ClientTemplate> {
        val templates = parsed.mapNotNull { template ->
            validateTemplate(ctx, template, scopesById, flowsById, receiversById)
        }
        return templates.associateBy { it.id }
    }

    private fun validateTemplate(
        ctx: ConfigParsingContext,
        parsed: ParsedClientTemplate,
        scopesById: Map<String, EnabledScope>,
        flowsById: Map<String, AuthorizationFlow>,
        receiversById: Map<String, Receiver>
    ): ClientTemplate? {
        val configKeyPrefix = "$TEMPLATES_CLIENTS_KEY.${parsed.id}"
        val subCtx = ctx.child()

        val allowedGrantTypes = fieldValidator.validateGrantTypes(
            subCtx, "$configKeyPrefix.allowed-grant-types", parsed.allowedGrantTypes
        )
        val authorizationFlow = fieldValidator.validateAuthorizationFlow(
            subCtx, "$configKeyPrefix.authorization-flow", parsed.authorizationFlowId, flowsById
        )
        val allowedScopes = fieldValidator.validateScopes(
            subCtx, "$configKeyPrefix.allowed-scopes", parsed.allowedScopes, scopesById
        )?.toSet()
        val defaultScopes = fieldValidator.validateDefaultScopes(
            subCtx, "$configKeyPrefix.default-scopes", parsed.defaultScopes, scopesById
        )
        val receivers = fieldValidator.validateReceivers(
            subCtx, "$configKeyPrefix.receivers", parsed.receivers, receiversById
        )
        // A template writing no list may still set every client's policy, each client listing its own receivers.
        if (parsed.receivers != null) {
            fieldValidator.validateOnFailure(
                subCtx, "$configKeyPrefix.webhooks.authorization.on-failure",
                parsed.authorizationWebhookOnFailure, receivers
            )
        }

        ctx.merge(subCtx)
        if (subCtx.hasErrors) return null

        return ClientTemplate(
            id = parsed.id,
            audienceId = parsed.audienceId,
            public = parsed.isPublic,
            allowedGrantTypes = allowedGrantTypes,
            authorizationFlow = authorizationFlow,
            allowedRedirectUris = parsed.allowedRedirectUris,
            returnUri = parsed.returnUri,
            allowedReturnUris = parsed.allowedReturnUris,
            allowedPostLogoutRedirectUris = parsed.allowedPostLogoutRedirectUris,
            allowedScopes = allowedScopes,
            defaultScopes = defaultScopes,
            receivers = receivers,
            authorizationWebhookOnFailure = parsed.authorizationWebhookOnFailure
        )
    }
}
