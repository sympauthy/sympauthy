package com.sympauthy.business.scope.granting.manager

import com.sympauthy.business.claim.model.CollectedClaim
import com.sympauthy.business.client.manager.ClientManager
import com.sympauthy.business.client.model.AuthorizationWebhookOnFailure
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.type.oauth2authorize.manager.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.scope.granting.model.GrantedBy
import com.sympauthy.business.scope.granting.model.ScopeGrantingMethodResult
import com.sympauthy.business.scope.manager.ScopeManager
import com.sympauthy.business.scope.model.EnabledScope
import com.sympauthy.business.scope.model.GrantableUserScope
import com.sympauthy.client.authorization.webhook.AuthorizationWebhookClient
import com.sympauthy.client.authorization.webhook.model.AuthorizationWebhookRequest
import com.sympauthy.client.authorization.webhook.model.AuthorizationWebhookResult
import com.sympauthy.client.remoteErrorType
import com.sympauthy.config.model.ClientsConfig
import com.sympauthy.config.model.EnabledClientsConfig
import com.sympauthy.platform.monitoring.loggerForClass
import com.sympauthy.platform.monitoring.manager.ConditionDeclarer
import com.sympauthy.platform.monitoring.manager.RemoteCallMonitor
import com.sympauthy.platform.monitoring.model.Condition
import com.sympauthy.platform.monitoring.model.Outcome
import com.sympauthy.platform.monitoring.model.RefusedCallException
import jakarta.inject.Inject
import jakarta.inject.Provider
import jakarta.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull

/**
 * Scope granting method that delegates authorization decisions to an external HTTP server
 * via a synchronous webhook call.
 *
 * When a client has an [AuthorizationWebhook][com.sympauthy.business.client.model.AuthorizationWebhook] configured,
 * this manager calls the webhook endpoint with the user context and requested scopes,
 * and maps the response to grant or deny decisions.
 *
 * A failed call is reported to the client's authorization webhook condition; what the authorization gets
 * on it is the client's `on-failure` policy, at once where the webhook's circuit breaker refuses to call it.
 *
 * This method is inserted before the rule-based granting in the
 * [UserScopeGrantingManager] pipeline.
 *
 * @see [UserScopeGrantingManager.getScopeGrantingMethods]
 */
@Singleton
class AuthorizationWebhookUserScopeGrantingManager(
    @Inject private val clientManagerProvider: Provider<ClientManager>,
    @Inject private val scopeManager: ScopeManager,
    @Inject private val authorizationWebhookClient: AuthorizationWebhookClient,
    @Inject private val authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager,
    @Inject private val remoteCallMonitor: RemoteCallMonitor,
    @Inject private val uncheckedClientsConfig: Flow<ClientsConfig>
) : ConditionDeclarer {

    private val logger = loggerForClass()

    /**
     * Call the authorization webhook configured on the client to determine which scopes to grant or deny.
     *
     * If no webhook is configured on the client, returns an empty result so scopes flow to the next method.
     *
     * The webhook may grant additional grantable scopes beyond those requested, as long as they are within
     * the client's `allowed-scopes` configuration.
     */
    suspend fun applyAuthorizationWebhookScopeGranting(
        session: InteractiveFlowSession,
        requestedScopes: List<EnabledScope>,
        collectedClaims: List<CollectedClaim>
    ): ScopeGrantingMethodResult {
        val onGoingSession = session as OnGoingInteractiveFlowSession
        val clientId = authorizationManager.fetchOAuth2(session).clientId
        val client = clientManagerProvider.get().findClientById(clientId)
        val authorizationWebhook = client.authorizationWebhook
            ?: return ScopeGrantingMethodResult()

        val request = AuthorizationWebhookRequest(
            userId = onGoingSession.userId.toString(),
            clientId = clientId,
            requestedScopes = requestedScopes.map { it.scope },
            claims = collectedClaims.associate { it.claim.id to it.value }
        )

        val result = try {
            remoteCallMonitor.observe(
                Condition.AuthorizationWebhook(client.id), WEBHOOK_OPERATION, Outcome::errorOf, ::verdictOf
            ) {
                authorizationWebhookClient.callWebhook(authorizationWebhook, request)
            }
        } catch (_: RefusedCallException) {
            return onFailure(authorizationWebhook.onFailure, requestedScopes)
        }
        return when (result) {
            is AuthorizationWebhookResult.Success -> {
                val response = result.response
                val granted = mutableListOf<EnabledScope>()
                val declined = mutableListOf<EnabledScope>()

                // Process requested scopes
                requestedScopes.forEach { scope ->
                    when (response.scopes[scope.scope]) {
                        GRANT -> granted.add(scope)
                        else -> declined.add(scope)
                    }
                }

                // Process additional scopes granted by the webhook beyond the requested ones
                val requestedScopeIds = requestedScopes.map { it.scope }.toSet()
                val allowedScopeIds = client.allowedScopes?.map { it.scope }?.toSet()
                response.scopes
                    .filter { (scopeId, decision) -> decision == GRANT && scopeId !in requestedScopeIds }
                    .forEach { (scopeId, _) ->
                        val scope = scopeManager.find(scopeId)
                        if (scope is GrantableUserScope && (allowedScopeIds == null || scopeId in allowedScopeIds)) {
                            granted.add(scope)
                        }
                    }

                logger.debug {
                    "Authorization webhook for client ${client.id} granted ${granted.size} scope(s) and " +
                        "declined ${declined.size} scope(s)."
                }

                ScopeGrantingMethodResult(
                    source = GrantedBy.WEBHOOK,
                    grantedScopes = granted,
                    declinedScopes = declined
                )
            }

            is AuthorizationWebhookResult.Failure -> onFailure(authorizationWebhook.onFailure, requestedScopes)
        }
    }

    /**
     * How a call to the webhook that answered [result] ended: every failure counts, a `4xx` included, for the reason
     * `docs/design/logging.md` gives.
     */
    private fun verdictOf(result: AuthorizationWebhookResult): RemoteCallMonitor.Verdict = when (result) {
        is AuthorizationWebhookResult.Success -> RemoteCallMonitor.Verdict.SUCCESS
        is AuthorizationWebhookResult.Failure -> RemoteCallMonitor.Verdict(
            Outcome.Error(result.cause?.remoteErrorType() ?: UNKNOWN_FAILURE),
            result.cause
        )
    }

    /**
     * What the authorization gets where the webhook could not answer it, which [policy] decides, whether the call
     * failed or the webhook's breaker refused to make it.
     */
    private fun onFailure(
        policy: AuthorizationWebhookOnFailure,
        requestedScopes: List<EnabledScope>
    ): ScopeGrantingMethodResult = when (policy) {
        AuthorizationWebhookOnFailure.DENY_ALL -> ScopeGrantingMethodResult(
            source = GrantedBy.WEBHOOK,
            grantedScopes = emptyList(),
            declinedScopes = requestedScopes
        )

        AuthorizationWebhookOnFailure.FALLBACK_TO_RULES -> ScopeGrantingMethodResult(
            source = GrantedBy.WEBHOOK
        )
    }

    /**
     * The authorization webhook of every client the configuration gives one, and none where the configuration is
     * invalid.
     */
    override suspend fun listDeclared(): List<Condition> =
        (uncheckedClientsConfig.firstOrNull() as? EnabledClientsConfig)?.clients.orEmpty()
            .filter { it.authorizationWebhook != null }
            .map { Condition.AuthorizationWebhook(it.id) }

    companion object {
        private const val GRANT = "grant"

        /**
         * The operation a call to the webhook is recorded under.
         */
        private const val WEBHOOK_OPERATION = "authorize"

        /**
         * What a failure the webhook client carried no cause for is typed by.
         */
        private const val UNKNOWN_FAILURE = "unknown"
    }
}
