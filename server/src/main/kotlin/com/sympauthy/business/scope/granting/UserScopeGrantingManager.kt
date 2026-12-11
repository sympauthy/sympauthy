package com.sympauthy.business.scope.granting

import com.sympauthy.business.claim.CollectedClaim
import com.sympauthy.business.client.Client
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2Authorize
import com.sympauthy.business.scope.BuiltInGrantableScope
import com.sympauthy.business.scope.BuiltInGrantableScopeId
import com.sympauthy.business.scope.EnabledScope
import com.sympauthy.business.scope.GrantableUserScope
import com.sympauthy.business.scope.ScopeManager
import com.sympauthy.business.scope.isAutoGrantedScope
import com.sympauthy.business.token.RefreshTokenGenerator
import com.sympauthy.config.features.FeaturesConfig
import com.sympauthy.config.features.orThrow
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * Manager in charge of determining which user scopes among the ones requested,
 * should be granted or declined.
 *
 * There are multiple methods that can grant/decline the requested scopes:
 * - call the third-party authorization delegation API configured for the client.
 * - scope granting rules will be applied.
 * - decline all.
 *
 * The scopes that have not been granted or declined by a higher order method will be passed to
 * the next one, and the process continues until there is no more scope or no more method.
 *
 * @see [ScopeGrantingRuleManager.applyUserScopeGrantingRules]
 */
@Singleton
class UserScopeGrantingManager(
    @Inject private val scopeManager: ScopeManager,
    @Inject private val refreshTokenGenerator: RefreshTokenGenerator,
    @Inject private val authorizationWebhookScopeGrantingManager: AuthorizationWebhookUserScopeGrantingManager,
    @Inject private val scopeGrantingRuleManager: ScopeGrantingRuleManager,
    @Inject private val featuresConfig: FeaturesConfig
) {

    /**
     * Pass the grantable scopes from the session's OAuth2 requested scopes through the chain of scope
     * granting methods. Consentable and client scopes are excluded from this pipeline.
     *
     * Built-in grantable scopes marked as [BuiltInGrantableScope.autoGranted] (e.g. `openid`) are automatically
     * granted when requested, without going through the granting rules, and no granting method may grant one the
     * request did not name. `offline_access` is declined instead where [client] cannot be issued a refresh token,
     * as [RefreshTokenGenerator.canIssueRefreshToken] says.
     *
     * Some methods may require access to the claims collected by the authorization flow during the authorization
     * process, it should be provided in the [audienceClaims] parameter. They are the claims of the audience
     * [oauth2] is an authorization for, read for that audience alone, as `docs/design/claims.md` has every
     * configured rule see them.
     *
     * [oauth2] and [client], the client it names, are the records the caller already resolved, so this loads
     * nothing it was handed.
     */
    suspend fun grantScopes(
        session: OnGoingInteractiveFlowSession,
        oauth2: InteractiveFlowSessionTypeOAuth2Authorize,
        client: Client,
        audienceClaims: List<CollectedClaim>
    ): UserGrantScopesResult {
        val allRequestedScopes = oauth2.requestedScopes.map {
            scopeManager.findOrThrow(it)
        }
        // Only grantable scopes go through the granting pipeline
        val requestedGrantableScopes = allRequestedScopes.filterIsInstance<GrantableUserScope>()

        // Auto-grant built-in grantable scopes that are marked as auto-granted (e.g. openid)
        val (autoGrantable, needsRules) = requestedGrantableScopes.partition { it.scope.isAutoGrantedScope() }
        val (autoGranted, autoDeclined) = autoGrantable.partition {
            it.scope != BuiltInGrantableScopeId.OFFLINE_ACCESS || refreshTokenGenerator.canIssueRefreshToken(client)
        }

        val results = mutableListOf<ScopeGrantingMethodResult>()
        if (autoGrantable.isNotEmpty()) {
            results.add(
                ScopeGrantingMethodResult(
                    grantedScopes = autoGranted,
                    declinedScopes = autoDeclined
                )
            )
        }

        getScopeGrantingMethods().forEach { method ->
            val unhandledRequestedScopes = getUnhandledRequestedScopes(
                requestedScopes = needsRules,
                results = results
            )
            val result = method.invoke(
                session,
                unhandledRequestedScopes,
                audienceClaims
            )
            // An auto-granted scope is granted on the request alone, never by a method granting beyond it.
            val grantedScopes = result.grantedScopes.filterNot { it.scope.isAutoGrantedScope() }
            results.add(result.copy(grantedScopes = grantedScopes))
        }

        return UserGrantScopesResult(
            requestedScopes = requestedGrantableScopes,
            results = results.toList()
        )
    }

    /**
     * Return the list of scope granting methods to apply.
     */
    internal fun getScopeGrantingMethods(): List<suspend (
        session: InteractiveFlowSession,
        requestedScopes: List<EnabledScope>,
        collectedClaims: List<CollectedClaim>
    ) -> ScopeGrantingMethodResult> {
        return listOf(
            authorizationWebhookScopeGrantingManager::applyAuthorizationWebhookScopeGranting,
            scopeGrantingRuleManager::applyUserScopeGrantingRules,
            this::applyDefaultBehavior
        )
    }

    fun getUnhandledRequestedScopes(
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

    internal suspend fun applyDefaultBehavior(
        @Suppress("UNUSED_PARAMETER") session: InteractiveFlowSession,
        requestedScopes: List<EnabledScope>,
        collectedClaims: List<CollectedClaim> = emptyList()
    ): ScopeGrantingMethodResult {
        val grantUnhandledScopes = featuresConfig.orThrow().grantUnhandledScopes
        return if (grantUnhandledScopes) {
            ScopeGrantingMethodResult(
                source = GrantedBy.RULE,
                grantedScopes = requestedScopes,
                declinedScopes = emptyList()
            )
        } else {
            ScopeGrantingMethodResult(
                source = GrantedBy.RULE,
                grantedScopes = emptyList(),
                declinedScopes = requestedScopes
            )
        }
    }
}

data class UserGrantScopesResult(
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

    /**
     * True if all granted scopes were auto-granted (built-in scopes with autoGranted flag),
     * meaning no granting method (webhook, rules, default behavior) contributed any scopes.
     */
    val allAutoGranted: Boolean
        get() = results
            .filter { it.source != null }
            .all { it.grantedScopes.isEmpty() }

    /**
     * Determines how the grantable scopes were granted based on the [ScopeGrantingMethodResult.source]
     * of each result that contributed granted scopes.
     * - [GrantedBy.AUTO] if only auto-granted scopes were granted.
     * - [GrantedBy.WEBHOOK] if the authorization webhook contributed granted scopes.
     * - [GrantedBy.RULE] otherwise (rules or default behavior contributed).
     */
    val grantedBy: GrantedBy
        get() = when {
            allAutoGranted -> GrantedBy.AUTO
            results.any { it.source == GrantedBy.WEBHOOK && it.grantedScopes.isNotEmpty() } -> GrantedBy.WEBHOOK
            else -> GrantedBy.RULE
        }
}
