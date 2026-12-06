package com.sympauthy.business.claim.manager

import com.sympauthy.business.claim.model.Claim
import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.config.auth.AuthConfig
import com.sympauthy.config.auth.orThrow
import com.sympauthy.config.claim.ClaimsConfig
import com.sympauthy.config.claim.orThrow
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * Provides unrestricted access to all claim definitions configured on this authorization server.
 *
 * No scope-based filtering is applied here. When listing claims to present to the end-user during the
 * authorization flow, use [com.sympauthy.business.claim.manager.ConsentAwareClaimManager] instead, which
 * filters claims on the end-user's consented scopes.
 */
@Singleton
class ClaimManager(
    @Inject private val uncheckedClaimsConfig: ClaimsConfig,
    @Inject private val uncheckedAuthConfig: AuthConfig
) {

    private val cachedClaimsMap by lazy {
        uncheckedClaimsConfig.orThrow().claims
            .associateBy { it.id }
    }

    /**
     * Return the [EnabledClaim] identified by [id], or null where there is none or the deployment turned it
     * off.
     *
     * Backed by a map built once, so looking up many ids in a row costs no more than the lookups.
     */
    fun findByIdOrNull(id: String): EnabledClaim? {
        return cachedClaimsMap[id] as? EnabledClaim
    }

    /**
     * Return all [EnabledClaim] this authorization server serves.
     */
    fun listEnabledClaims(): List<EnabledClaim> {
        return cachedClaimsMap.values.filterIsInstance<EnabledClaim>()
    }

    /**
     * Return all [Claim] configured on this authorization server, including disabled ones.
     */
    fun listAllClaims(): List<Claim> {
        return cachedClaimsMap.values.toList()
    }

    /**
     * List all [Claim] that we want to present to the end-user during the authentication flow.
     */
    fun listClaimsCollectedInFlow(): List<EnabledClaim> {
        return listEnabledClaims().filter(EnabledClaim::collectedInFlow)
    }

    /**
     * Return all [Claim] required to be provided by the end-user during its authorization flow.
     */
    fun listRequiredClaims(): List<EnabledClaim> {
        return listEnabledClaims().filter(EnabledClaim::required)
    }

    /**
     * Return all [Claim] configured as identifier claims.
     */
    fun listIdentifierClaims(): List<EnabledClaim> {
        return uncheckedAuthConfig.orThrow()
            .identifierClaims
            .mapNotNull { findByIdOrNull(it) }
    }
}
