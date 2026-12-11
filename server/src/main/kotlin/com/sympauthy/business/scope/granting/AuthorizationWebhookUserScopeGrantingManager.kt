package com.sympauthy.business.scope.granting

import com.sympauthy.business.claim.CollectedClaim
import com.sympauthy.business.client.AuthorizationWebhookOnFailure
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.scope.EnabledScope
import com.sympauthy.business.scope.GrantableUserScope
import com.sympauthy.business.scope.ScopeManager
import com.sympauthy.business.scope.isAutoGrantedScope
import com.sympauthy.client.authorization.webhook.AuthorizationWebhookClient
import com.sympauthy.client.authorization.webhook.AuthorizationWebhookRequest
import com.sympauthy.client.authorization.webhook.AuthorizationWebhookResult
import com.sympauthy.platform.health.Condition
import com.sympauthy.platform.health.RefusedCallException
import com.sympauthy.platform.health.RemoteCallMonitor
import com.sympauthy.platform.log.loggerForClass
import com.sympauthy.platform.remoteErrorType
import com.sympauthy.platform.telemetry.Outcome
import jakarta.inject.Inject
import jakarta.inject.Provider
import jakarta.inject.Singleton

/**
 * Scope granting method that delegates authorization decisions to an external HTTP server
 * via a synchronous webhook call.
 *
 * When one of a client's receivers declares the authorization callback, this manager calls that receiver with the
 * user context and requested scopes, and maps the response to grant or deny decisions.
 *
 * A failed call is reported to the condition of the receiver the webhook is sent to, whichever client it was made
 * for; what the authorization gets on it is the client's `on-failure` policy, at once where the receiver's circuit
 * breaker refuses to call it.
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
    @Inject private val remoteCallMonitor: RemoteCallMonitor
) {

    private val logger = loggerForClass()

    /**
     * Call the authorization webhook configured on the client to determine which scopes to grant or deny.
     *
     * If no webhook is configured on the client, returns an empty result so scopes flow to the next method.
     *
     * The webhook may grant additional grantable scopes beyond those requested, as long as they are within
     * the client's `allowed-scopes` configuration, except the auto-granted ones, such as `openid` and
     * `offline_access`, which are granted on the request alone.
     */
    suspend fun applyAuthorizationWebhookScopeGranting(
        session: InteractiveFlowSession,
        requestedScopes: List<EnabledScope>,
        collectedClaims: List<CollectedClaim>
    ): ScopeGrantingMethodResult {
        val onGoingSession = session as OnGoingInteractiveFlowSession
        val clientId = authorizationManager.fetchOAuth2(session).clientId
        val client = clientManagerProvider.get().findClientById(clientId)
        val receiver = client.authorizationWebhookReceiver
            ?: return ScopeGrantingMethodResult()
        // Present on every receiver declaring the callback, which is what made it the client's webhook receiver.
        val authorization = receiver.authorization ?: return ScopeGrantingMethodResult()

        val request = AuthorizationWebhookRequest(
            userId = onGoingSession.userId.toString(),
            clientId = clientId,
            requestedScopes = requestedScopes.map { it.scope },
            claims = collectedClaims.associate { it.claim.id to it.value }
        )

        val result = try {
            remoteCallMonitor.observe(
                Condition.Receiver(receiver.id), WEBHOOK_OPERATION, Outcome::errorOf, ::verdictOf
            ) {
                authorizationWebhookClient.callWebhook(authorization, request)
            }
        } catch (_: RefusedCallException) {
            return onFailure(client.authorizationWebhookOnFailure, requestedScopes)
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
                        if (scope is GrantableUserScope &&
                            !scopeId.isAutoGrantedScope() &&
                            (allowedScopeIds == null || scopeId in allowedScopeIds)
                        ) {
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

            is AuthorizationWebhookResult.Failure -> onFailure(client.authorizationWebhookOnFailure, requestedScopes)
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
