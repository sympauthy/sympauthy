package com.sympauthy.business.scope.granting.manager

import com.sympauthy.business.client.model.Client
import com.sympauthy.business.scope.granting.model.ScopeGrantingMethodResult
import com.sympauthy.business.scope.model.ClientScope
import com.sympauthy.business.scope.model.EnabledScope
import com.sympauthy.config.features.FeaturesConfig
import com.sympauthy.config.features.orThrow
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * Manager in charge of determining which client scopes among the ones requested
 * in a client_credentials flow should be granted or declined.
 *
 * @see [ScopeGrantingRuleManager.applyClientScopeGrantingRules]
 */
@Singleton
class ClientScopeGrantingManager(
    @Inject private val scopeGrantingRuleManager: ScopeGrantingRuleManager,
    @Inject private val featuresConfig: FeaturesConfig
) {

    /**
     * Pass the requested [ClientScope] through the chain of client scope granting methods.
     */
    suspend fun grantClientScopes(
        client: Client,
        requestedScopes: List<ClientScope>
    ): ClientGrantScopesResult {
        val results = mutableListOf<ScopeGrantingMethodResult>()

        // Apply client scope granting rules
        val ruleResult = scopeGrantingRuleManager.applyClientScopeGrantingRules(
            client = client,
            requestedScopes = requestedScopes,
        )
        results.add(ruleResult)

        // Apply default behavior for unhandled scopes
        val unhandledScopes = getUnhandledRequestedScopes(requestedScopes, results)
        val defaultResult = applyDefaultBehavior(unhandledScopes)
        results.add(defaultResult)

        return ClientGrantScopesResult(
            requestedScopes = requestedScopes,
            results = results.toList()
        )
    }

    private fun getUnhandledRequestedScopes(
        requestedScopes: List<EnabledScope>,
        results: List<ScopeGrantingMethodResult>
    ): List<EnabledScope> {
        val unhandledRequestedScopes = requestedScopes.toMutableSet()
        results.forEach {
            unhandledRequestedScopes.removeAll(it.grantedScopes)
            unhandledRequestedScopes.removeAll(it.declinedScopes)
        }
        return unhandledRequestedScopes.toList()
    }

    private fun applyDefaultBehavior(
        requestedScopes: List<EnabledScope>
    ): ScopeGrantingMethodResult {
        val grantUnhandledScopes = featuresConfig.orThrow().grantUnhandledScopes
        return if (grantUnhandledScopes) {
            ScopeGrantingMethodResult(
                grantedScopes = requestedScopes,
                declinedScopes = emptyList()
            )
        } else {
            ScopeGrantingMethodResult(
                grantedScopes = emptyList(),
                declinedScopes = requestedScopes
            )
        }
    }
}

data class ClientGrantScopesResult(
    val requestedScopes: List<EnabledScope>,
    val results: List<ScopeGrantingMethodResult>
) {

    /**
     * List of [EnabledScope] that have been granted after all scope-granting methods have been applied.
     */
    val grantedScopes = results.fold(emptyList<EnabledScope>()) { acc, result -> acc + result.grantedScopes }

    /**
     * List of [EnabledScope] that have been declined after all scope-granting methods have been applied.
     */
    val declinedScopes = results.fold(emptyList<EnabledScope>()) { acc, result -> acc + result.declinedScopes }
}
