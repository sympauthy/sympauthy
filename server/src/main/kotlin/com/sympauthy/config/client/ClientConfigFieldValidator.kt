package com.sympauthy.config.client

import com.sympauthy.business.client.AuthorizationWebhookOnFailure
import com.sympauthy.business.client.GrantType
import com.sympauthy.business.flow.AuthorizationFlow
import com.sympauthy.business.receiver.Callback
import com.sympauthy.business.receiver.Receiver
import com.sympauthy.business.scope.ClientScope
import com.sympauthy.business.scope.EnabledScope
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.exception.configExceptionOf
import jakarta.inject.Singleton

/**
 * Validation methods for the fields a client and the template it takes its defaults from both declare:
 * the cross-domain references and the business rules over each of them.
 */
@Singleton
class ClientConfigFieldValidator {

    /**
     * Validate that REFRESH_TOKEN requires AUTHORIZATION_CODE.
     */
    fun validateGrantTypes(
        ctx: ConfigParsingContext,
        configKey: String,
        grantTypes: Set<GrantType>?
    ): Set<GrantType>? {
        if (grantTypes == null) return null
        if (GrantType.REFRESH_TOKEN in grantTypes && GrantType.AUTHORIZATION_CODE !in grantTypes) {
            ctx.addError(
                configExceptionOf(
                    configKey, "config.client.allowed_grant_types.refresh_token_requires_authorization_code"
                )
            )
            return null
        }
        return grantTypes
    }

    /**
     * Look up an authorization flow by ID among the [flowsById] the server serves.
     */
    fun validateAuthorizationFlow(
        ctx: ConfigParsingContext,
        key: String,
        flowId: String?,
        flowsById: Map<String, AuthorizationFlow>
    ): AuthorizationFlow? {
        if (flowId == null) return null
        val flow = flowsById[flowId]
        if (flow == null) {
            ctx.addError(
                configExceptionOf(
                    key, "config.client.authorization_flow.invalid",
                    "flow" to flowId,
                    "flows" to flowsById.keys.joinToString(", ")
                )
            )
        }
        return flow
    }

    /**
     * Look up scopes by name among the [scopesById] the server serves.
     *
     * When [audienceId] is provided, also validates that each scope belongs to the given audience
     * (or has no audience restriction).
     */
    fun validateScopes(
        ctx: ConfigParsingContext,
        key: String,
        scopes: List<String>?,
        scopesById: Map<String, EnabledScope>,
        audienceId: String? = null
    ): List<EnabledScope>? {
        if (scopes == null) return null

        return scopes.mapIndexedNotNull { index, scope ->
            val verifiedScope = scopesById[scope]
            if (verifiedScope == null) {
                ctx.addError(
                    configExceptionOf(
                        "$key[$index]", "config.client.scope.invalid",
                        "scope" to scope
                    )
                )
                return@mapIndexedNotNull null
            }
            if (audienceId != null
                && verifiedScope.audienceId != null
                && verifiedScope.audienceId != audienceId
            ) {
                ctx.addError(
                    configExceptionOf(
                        "$key[$index]", "config.client.scope.audience_mismatch",
                        "scope" to scope,
                        "scopeAudience" to verifiedScope.audienceId,
                        "clientAudience" to audienceId
                    )
                )
                return@mapIndexedNotNull null
            }
            verifiedScope
        }
    }

    /**
     * Look up default scopes the way [validateScopes] does, and also refuse a [ClientScope] among
     * them under `config.client.default_scopes.not_user_scope`, against the index it was written at.
     *
     * A client scope never reaches a person's token (`docs/design/security.md`), so one named here
     * is refused once, at startup, rather than at every authorization request naming no scope.
     */
    fun validateDefaultScopes(
        ctx: ConfigParsingContext,
        key: String,
        scopes: List<String>?,
        scopesById: Map<String, EnabledScope>,
        audienceId: String? = null
    ): List<EnabledScope>? {
        scopes?.forEachIndexed { index, scope ->
            if (scopesById[scope] is ClientScope) {
                ctx.addError(
                    configExceptionOf(
                        "$key[$index]", "config.client.default_scopes.not_user_scope",
                        "scope" to scope
                    )
                )
            }
        }
        return validateScopes(ctx, key, scopes, scopesById, audienceId)
    }

    /**
     * Look up the receivers [receiverIds] lists among the [receiversById] the deployment declares.
     *
     * An id no receiver carries is refused under `config.client.receiver.not_found`, listing the receivers declared,
     * and an id listed twice under `config.client.receivers.duplicate`, each against the index it was written at.
     * A list in which two receivers declare [Callback.AUTHORIZATION] is refused under
     * `config.client.receivers.authorization_declared_twice` against [key]: an authorization waits on one answer. A
     * list in which two receivers declare [Callback.SHARED_SIGNALS] is refused under
     * `config.client.receivers.shared_signals_declared_twice` against [key]: a client has one stream.
     *
     * Returns null where [receiverIds] is null, and where the list was refused.
     */
    fun validateReceivers(
        ctx: ConfigParsingContext,
        key: String,
        receiverIds: List<String>?,
        receiversById: Map<String, Receiver>
    ): List<Receiver>? {
        if (receiverIds == null) return null
        val subCtx = ctx.child()
        val seen = mutableSetOf<String>()
        val receivers = receiverIds.mapIndexedNotNull { index, receiverId ->
            if (!seen.add(receiverId)) {
                subCtx.addError(
                    configExceptionOf(
                        "$key[$index]", "config.client.receivers.duplicate",
                        "receiver" to receiverId
                    )
                )
                return@mapIndexedNotNull null
            }
            val receiver = receiversById[receiverId]
            if (receiver == null) {
                subCtx.addError(
                    configExceptionOf(
                        "$key[$index]", "config.client.receiver.not_found",
                        "receiver" to receiverId,
                        "availableReceivers" to receiversById.keys.joinToString(", ")
                    )
                )
            }
            receiver
        }
        mapOf(
            Callback.AUTHORIZATION to "config.client.receivers.authorization_declared_twice",
            Callback.SHARED_SIGNALS to "config.client.receivers.shared_signals_declared_twice"
        ).forEach { (callback, errorCode) ->
            val declaring = receivers.filter { it.receives(callback) }
            if (declaring.size > 1) {
                subCtx.addError(
                    configExceptionOf(key, errorCode, "receivers" to declaring.joinToString(", ") { it.id })
                )
            }
        }
        ctx.merge(subCtx)
        return receivers.takeIf { !subCtx.hasErrors }
    }

    /**
     * Refuse the [onFailure] policy written at [key] under
     * `config.client.webhooks.authorization.on_failure.unnecessary` where none of [receivers] declares
     * [Callback.AUTHORIZATION], since no authorization would ever follow it.
     *
     * A policy that was not written, or a list of [receivers] that could not be resolved, has nothing to refuse.
     */
    fun validateOnFailure(
        ctx: ConfigParsingContext,
        key: String,
        onFailure: AuthorizationWebhookOnFailure?,
        receivers: List<Receiver>?
    ) {
        if (onFailure == null || receivers == null) return
        if (receivers.none { it.receives(Callback.AUTHORIZATION) }) {
            ctx.addError(configExceptionOf(key, "config.client.webhooks.authorization.on_failure.unnecessary"))
        }
    }
}
