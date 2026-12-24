package com.sympauthy.config.client

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.client.AuthorizationWebhookOnFailure
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.GrantType
import com.sympauthy.business.flow.AuthorizationFlow
import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.business.receiver.Receiver
import com.sympauthy.business.scope.BuiltInGrantableScopeId
import com.sympauthy.business.scope.EnabledScope
import com.sympauthy.business.sharedsignals.SecurityEventType
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.client.ClientConfigurationProperties.Companion.CLIENTS_KEY
import com.sympauthy.config.client.ClientTemplateConfigurationProperties.Companion.TEMPLATES_CLIENTS_KEY
import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.config.flow.AuthorizationFlowConfigurationProperties.Companion.AUTHORIZATION_FLOWS_KEY
import com.sympauthy.config.receiver.ReceiverConfigurationProperties.Companion.RECEIVERS_KEY
import com.sympauthy.config.refuseReservedIdentifier
import com.sympauthy.platform.wireName
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Singleton
class ClientsConfigValidator(
    @Inject private val fieldValidator: ClientConfigFieldValidator
) {

    fun validate(
        ctx: ConfigParsingContext,
        parsed: List<ParsedClient>,
        audiencesById: Map<String, Audience>,
        scopesById: Map<String, EnabledScope>,
        flowsById: Map<String, AuthorizationFlow>,
        receiversById: Map<String, Receiver>,
        defaultTemplateFlow: AuthorizationFlow?
    ): List<Client> {
        val clients = parsed.mapNotNull { client ->
            validateClient(ctx, client, audiencesById, scopesById, flowsById, receiversById)
        }
        validateReceiversAreReferenced(ctx, parsed, receiversById)
        validateSessionRevokedIsReachable(ctx, parsed, receiversById)
        validateConsentPagesAreDeclared(ctx, clients, defaultTemplateFlow)
        return clients
    }

    /**
     * Refuse every flow serving a client that asks for consent — a third-party client, or a first-party client of an
     * audience whose first-party consent is prompted — and declaring no consent page, once per flow, against its
     * `consent` key. A client allowed no `authorization_code` never reaches a flow, and is not looked at.
     *
     * A client whose own declaration and template name no flow is served by the flow of the `default` template,
     * [defaultTemplateFlow], as an authorization resolves it, and by the flow bundled with the server where that names
     * none either — which declares a consent page.
     */
    private fun validateConsentPagesAreDeclared(
        ctx: ConfigParsingContext,
        clients: List<Client>,
        defaultTemplateFlow: AuthorizationFlow?
    ) {
        clients.asSequence()
            .filter(Client::asksConsent)
            .filter { it.supportsGrantType(GrantType.AUTHORIZATION_CODE) }
            .mapNotNull { (it.authorizationFlow ?: defaultTemplateFlow) as? InteractiveFlow }
            .filter { it.consentUri == null }
            .distinctBy(InteractiveFlow::id)
            .forEach { flow ->
                ctx.addError(
                    configExceptionOf("$AUTHORIZATION_FLOWS_KEY.${flow.id}.consent", "config.flow.consent.missing")
                )
            }
    }

    private fun validateClient(
        ctx: ConfigParsingContext,
        parsed: ParsedClient,
        audiencesById: Map<String, Audience>,
        scopesById: Map<String, EnabledScope>,
        flowsById: Map<String, AuthorizationFlow>,
        receiversById: Map<String, Receiver>
    ): Client? {
        val subCtx = ctx.child()
        val configKeyPrefix = "$CLIENTS_KEY.${parsed.id}"

        subCtx.refuseReservedIdentifier(configKeyPrefix, parsed.id)

        // Validate audience cross-reference.
        val audience = validateAndResolveAudience(subCtx, parsed, audiencesById, configKeyPrefix)

        // Validate secret for non-public clients.
        if (!parsed.isPublic && parsed.secret == null) {
            subCtx.addError(configExceptionOf("$configKeyPrefix.secret", "config.missing"))
        }

        // Validate grant types (already resolved with template fallback by parser).
        val allowedGrantTypes = if (parsed.allowedGrantTypes != null) {
            fieldValidator.validateGrantTypes(
                subCtx, "$configKeyPrefix.allowed-grant-types", parsed.allowedGrantTypes
            )
        } else {
            subCtx.addError(
                configExceptionOf(
                    "$configKeyPrefix.allowed-grant-types",
                    "config.client.allowed_grant_types.missing",
                    "supportedValues" to GrantType.entries.joinToString(", ") { it.wireName }
                )
            )
            null
        }

        // Validate authorization flow.
        val authorizationFlow = when {
            parsed.authorizationFlowId != null -> fieldValidator.validateAuthorizationFlow(
                subCtx, "$configKeyPrefix.authorization-flow", parsed.authorizationFlowId, flowsById
            )

            else -> parsed.template?.authorizationFlow
        }

        // Validate redirect URIs (already resolved with template fallback by parser).
        val allowedRedirectUris = if (allowedGrantTypes?.contains(GrantType.AUTHORIZATION_CODE) != false) {
            if (parsed.allowedRedirectUris != null) {
                parsed.allowedRedirectUris
            } else {
                subCtx.addError(
                    configExceptionOf(
                        "$configKeyPrefix.allowed-redirect-uris",
                        "config.client.allowed_redirect_uris.missing"
                    )
                )
                null
            }
        } else {
            if (parsed.hasExplicitRedirectUris) {
                subCtx.addError(
                    configExceptionOf(
                        "$configKeyPrefix.allowed-redirect-uris",
                        "config.client.allowed_redirect_uris.unnecessary"
                    )
                )
            }
            emptyList()
        }

        // A client is issued an id token only by an authorization, so one allowed none is never logged out.
        val allowedPostLogoutRedirectUris = if (allowedGrantTypes?.contains(GrantType.AUTHORIZATION_CODE) != false) {
            parsed.allowedPostLogoutRedirectUris.orEmpty()
        } else {
            if (parsed.hasExplicitPostLogoutRedirectUris) {
                subCtx.addError(
                    configExceptionOf(
                        "$configKeyPrefix.allowed-post-logout-redirect-uris",
                        "config.client.allowed_post_logout_redirect_uris.unnecessary"
                    )
                )
            }
            emptyList()
        }

        // Validate scopes.
        val errorsBeforeScopes = subCtx.errors.size
        val allowedScopes = when {
            parsed.allowedScopes != null -> fieldValidator.validateScopes(
                subCtx, "$configKeyPrefix.allowed-scopes", parsed.allowedScopes, scopesById,
                audienceId = parsed.audienceId
            )?.toSet()

            else -> parsed.template?.allowedScopes?.also {
                validateInheritedScopesAudience(subCtx, configKeyPrefix, parsed, "allowed-scopes", it)
            }
        }
        val defaultScopes = when {
            parsed.defaultScopes != null -> fieldValidator.validateDefaultScopes(
                subCtx, "$configKeyPrefix.default-scopes", parsed.defaultScopes, scopesById,
                audienceId = parsed.audienceId
            )

            else -> parsed.template?.defaultScopes?.also {
                validateInheritedScopesAudience(subCtx, configKeyPrefix, parsed, "default-scopes", it)
            }
        }
        // A list that lost an entry to an error above is not the list the file holds, and holding the
        // two to each other would report a scope as disallowed against a line that allows it.
        if (subCtx.errors.size == errorsBeforeScopes) {
            validateDefaultScopesAreAllowed(subCtx, configKeyPrefix, parsed, allowedScopes, defaultScopes)
        }
        if (allowedGrantTypes != null && GrantType.REFRESH_TOKEN !in allowedGrantTypes) {
            refuseOfflineAccess(subCtx, configKeyPrefix, parsed, "allowed-scopes", parsed.allowedScopes, allowedScopes)
            refuseOfflineAccess(subCtx, configKeyPrefix, parsed, "default-scopes", parsed.defaultScopes, defaultScopes)
        }

        // A client's own list replaces its template's whole, and an empty one references none.
        val receivers = if (parsed.receivers != null) {
            fieldValidator.validateReceivers(subCtx, "$configKeyPrefix.receivers", parsed.receivers, receiversById)
        } else {
            parsed.template?.receivers.orEmpty()
        }
        // Only a policy written on the client is refused: one it inherits was written nowhere it could not apply.
        // A client inheriting from a template that could not be found has receivers nobody knows, and the template
        // it names is already refused.
        if (!parsed.hasUnresolvedTemplate || parsed.receivers != null) {
            fieldValidator.validateOnFailure(
                subCtx, "$configKeyPrefix.webhooks.authorization.on-failure",
                parsed.authorizationWebhookOnFailure, receivers
            )
        }

        ctx.merge(subCtx)
        // A kind the client does not state was refused as it was parsed.
        if (subCtx.hasErrors || parsed.kind == null) return null

        return Client(
            id = parsed.id,
            displayName = parsed.displayName,
            kind = parsed.kind,
            secret = parsed.secret,
            audience = audience!!,
            public = parsed.isPublic,
            allowedGrantTypes = allowedGrantTypes!!,
            authorizationFlow = authorizationFlow,
            allowedRedirectUris = allowedRedirectUris!!,
            returnUri = parsed.returnUri,
            allowedReturnUris = parsed.allowedReturnUris.orEmpty(),
            allowedPostLogoutRedirectUris = allowedPostLogoutRedirectUris,
            allowedScopes = allowedScopes,
            defaultScopes = defaultScopes,
            receivers = receivers!!,
            authorizationWebhookOnFailure = parsed.authorizationWebhookOnFailure
                ?: parsed.template?.authorizationWebhookOnFailure
                ?: AuthorizationWebhookOnFailure.DENY_ALL
        )
    }

    /**
     * Refuse the client when one of the [scopes] it inherits as its list of [name] belongs to an
     * audience other than its own.
     *
     * A list the client writes is held to its audience as it is resolved, and a template's cannot be:
     * a client may name an audience of its own, so the only audience that decides is the client's,
     * and it is known only here. The default scopes need it because a request naming no scope is
     * granted them without being checked again, and the allowed scopes because every read trusting
     * them would otherwise have to.
     *
     * The error is against the client and names the template key the scope was written at. An
     * inherited list has no position under the client, and the same scope written twice in it is
     * one mistake.
     */
    private fun validateInheritedScopesAudience(
        ctx: ConfigParsingContext,
        configKeyPrefix: String,
        parsed: ParsedClient,
        name: String,
        scopes: Collection<EnabledScope>
    ) {
        val clientAudienceId = parsed.audienceId ?: return
        val scopesKey = scopesKey(configKeyPrefix, parsed, name, inherited = true)
        scopes.distinctBy { it.scope }.forEach { scope ->
            val scopeAudienceId = scope.audienceId
            if (scopeAudienceId != null && scopeAudienceId != clientAudienceId) {
                ctx.addError(
                    configExceptionOf(
                        "$configKeyPrefix.$name",
                        "config.client.scope.inherited_audience_mismatch",
                        "scope" to scope.scope,
                        "scopesKey" to scopesKey,
                        "scopeAudience" to scopeAudienceId,
                        "clientAudience" to clientAudienceId
                    )
                )
            }
        }
    }

    /**
     * Refuse the client when one of its [defaultScopes] is outside its [allowedScopes].
     *
     * The default scopes are what a request naming no scope at all is granted, and nothing on that
     * path puts them through the allowed set, so the contradiction is refused here rather than
     * resolved.
     *
     * The error is against the client, which is what the contradiction belongs to: a template one
     * client narrows below is still right for every other client on it. The message names the key
     * each of the two lists was written at, so neither half sends the operator to a line they do
     * not have.
     *
     * A client allowing every scope has nothing to contradict, and so does one defaulting to none.
     */
    private fun validateDefaultScopesAreAllowed(
        ctx: ConfigParsingContext,
        configKeyPrefix: String,
        parsed: ParsedClient,
        allowedScopes: Set<EnabledScope>?,
        defaultScopes: List<EnabledScope>?
    ) {
        if (allowedScopes == null || defaultScopes == null) return
        val ownDefaults = parsed.defaultScopes != null
        val defaultScopesKey = scopesKey(configKeyPrefix, parsed, "default-scopes", inherited = !ownDefaults)
        val allowedScopesKey = scopesKey(
            configKeyPrefix, parsed, "allowed-scopes", inherited = parsed.allowedScopes == null
        )
        val allowed = allowedScopes.joinToString(", ") { it.scope }
        val offending = defaultScopes.withIndex().filter { (_, scope) -> scope !in allowedScopes }
        // An index locates an entry of a list the client wrote; an inherited one has no position
        // under the client at all, and the same scope written twice in it is one mistake.
        val reported = if (ownDefaults) offending else offending.distinctBy { it.value }
        reported.forEach { (index, scope) ->
            ctx.addError(
                configExceptionOf(
                    if (ownDefaults) "$configKeyPrefix.default-scopes[$index]"
                    else "$configKeyPrefix.default-scopes",
                    "config.client.default_scopes.not_allowed",
                    "scope" to scope.scope,
                    "defaultScopesKey" to defaultScopesKey,
                    "allowedScopesKey" to allowedScopesKey,
                    "allowedScopes" to allowed
                )
            )
        }
    }

    /**
     * Refuse the client, not allowed the refresh token grant, when its list of [name] names `offline_access`: it
     * could never be issued the refresh token the scope asks for.
     *
     * [ownScopes] is the list the client wrote, null where it inherits [resolvedScopes] from its template. The error
     * is against the client either way, naming the key the list was written at, for the reason
     * [validateDefaultScopesAreAllowed] gives: a template's lists are not held to the template's own grant types,
     * since a client built from it may name its own.
     */
    private fun refuseOfflineAccess(
        ctx: ConfigParsingContext,
        configKeyPrefix: String,
        parsed: ParsedClient,
        name: String,
        ownScopes: List<String>?,
        resolvedScopes: Collection<EnabledScope>?
    ) {
        val scopesKey = scopesKey(configKeyPrefix, parsed, name, inherited = ownScopes == null)
        val keys = if (ownScopes != null) {
            ownScopes.withIndex()
                .filter { it.value == BuiltInGrantableScopeId.OFFLINE_ACCESS }
                .map { "$configKeyPrefix.$name[${it.index}]" }
        } else if (resolvedScopes?.any { it.scope == BuiltInGrantableScopeId.OFFLINE_ACCESS } == true) {
            listOf("$configKeyPrefix.$name")
        } else {
            emptyList()
        }
        keys.forEach { key ->
            ctx.addError(
                configExceptionOf(
                    key,
                    "config.client.scope.offline_access_requires_refresh_token",
                    "scope" to BuiltInGrantableScopeId.OFFLINE_ACCESS,
                    "scopesKey" to scopesKey
                )
            )
        }
    }

    /**
     * The configuration key a client's list of [name] was written at: the client's own where it
     * names one, and the template it falls back on where it does not.
     */
    private fun scopesKey(
        configKeyPrefix: String,
        parsed: ParsedClient,
        name: String,
        inherited: Boolean
    ): String {
        val templateId = parsed.template?.id
        return if (inherited && templateId != null) "$TEMPLATES_CLIENTS_KEY.$templateId.$name"
        else "$configKeyPrefix.$name"
    }

    /**
     * Refuse every receiver of [receiversById] that no client of [parsed] references, through the list it writes or
     * the one its template gives it, under `config.receiver.unreferenced`: it would be a condition on `/health` that
     * nothing ever calls.
     *
     * Nothing is refused while a client inheriting its list names a template that could not be found: the template it
     * meant may be the one referencing the receiver, and the name it wrote is already refused.
     */
    private fun validateReceiversAreReferenced(
        ctx: ConfigParsingContext,
        parsed: List<ParsedClient>,
        receiversById: Map<String, Receiver>
    ) {
        if (parsed.any { it.hasUnresolvedTemplate && it.receivers == null }) return
        val referenced = parsed.flatMapTo(mutableSetOf()) { client ->
            client.receivers ?: client.template?.receivers?.map(Receiver::id).orEmpty()
        }
        receiversById.keys.filter { it !in referenced }.forEach { receiverId ->
            ctx.addError(configExceptionOf("$RECEIVERS_KEY.$receiverId", "config.receiver.unreferenced"))
        }
    }

    /**
     * Refuse every receiver of [receiversById] whose stream lists [SecurityEventType.SESSION_REVOKED] while no client
     * of [parsed] referencing it is allowed [GrantType.AUTHORIZATION_CODE], under
     * `config.receiver.shared_signals.events.unreachable`: only an authorization opens a session to revoke, so the
     * event would never be sent.
     *
     * Nothing is refused while a client's references or its grant types could not be read: the client they would
     * have named may be the one opening sessions, and what could not be read is already refused.
     */
    private fun validateSessionRevokedIsReachable(
        ctx: ConfigParsingContext,
        parsed: List<ParsedClient>,
        receiversById: Map<String, Receiver>
    ) {
        if (parsed.any { (it.hasUnresolvedTemplate && it.receivers == null) || it.allowedGrantTypes == null }) return
        receiversById.values
            .filter { it.sharedSignals?.events?.contains(SecurityEventType.SESSION_REVOKED) == true }
            .filter { receiver ->
                parsed.none { client ->
                    val references = client.receivers ?: client.template?.receivers?.map(Receiver::id).orEmpty()
                    receiver.id in references &&
                        GrantType.AUTHORIZATION_CODE in client.allowedGrantTypes.orEmpty()
                }
            }
            .forEach { receiver ->
                ctx.addError(
                    configExceptionOf(
                        "$RECEIVERS_KEY.${receiver.id}.shared-signals.events",
                        "config.receiver.shared_signals.events.unreachable",
                        "event" to SecurityEventType.SESSION_REVOKED.uri
                    )
                )
            }
    }

    private fun validateAndResolveAudience(
        ctx: ConfigParsingContext,
        parsed: ParsedClient,
        audiencesById: Map<String, Audience>,
        configKeyPrefix: String
    ): Audience? {
        val audienceId = parsed.audienceId
        if (audienceId == null) {
            ctx.addError(configExceptionOf("$configKeyPrefix.audience", "config.client.audience.missing"))
            return null
        }
        val audience = audiencesById[audienceId]
        if (audience == null) {
            ctx.addError(
                configExceptionOf(
                    "$configKeyPrefix.audience",
                    "config.client.audience.not_found",
                    "audience" to audienceId,
                    "availableAudiences" to audiencesById.keys.joinToString(", ")
                )
            )
        }
        return audience
    }
}
