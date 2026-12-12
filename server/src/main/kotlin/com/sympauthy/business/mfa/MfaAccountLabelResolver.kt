package com.sympauthy.business.mfa

import com.sympauthy.business.claim.ClaimManager
import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.user.User
import com.sympauthy.config.auth.AuthConfig
import com.sympauthy.config.auth.orThrow
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.net.URI

/**
 * Names this server and an account the way a person's authenticator shows them beside a second factor: the entry a
 * TOTP authenticator lists, and the passkey a device offers.
 */
@Singleton
class MfaAccountLabelResolver(
    @Inject private val claimManager: ClaimManager,
    @Inject private val collectedClaimManager: CollectedClaimManager,
    @Inject private val uncheckedAuthConfig: AuthConfig
) {

    /**
     * This server's name: the host of the configured `auth.issuer` (e.g. "auth.example.com"), or the issuer as written
     * where it has no host.
     */
    fun resolveIssuer(): String {
        val issuerUrl = uncheckedAuthConfig.orThrow().issuer
        return try {
            URI(issuerUrl).host ?: issuerUrl
        } catch (_: Exception) {
            issuerUrl
        }
    }

    /**
     * The name of [user]: the first collected value among the configured identifier claims, in their configured
     * order, falling back to the user id when none are available.
     */
    suspend fun resolveAccount(user: User): String {
        val collectedClaims = collectedClaimManager.findIdentifierByUserId(user.id)
        return claimManager.listIdentifierClaims()
            .firstNotNullOfOrNull { claim ->
                collectedClaims.firstOrNull { it.claim.id == claim.id }?.value
            }
            ?.toString()
            ?: user.id.toString()
    }
}
