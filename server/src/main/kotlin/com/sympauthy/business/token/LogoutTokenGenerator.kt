package com.sympauthy.business.token

import com.sympauthy.business.claim.OpenIdConnectClaimId
import com.sympauthy.business.jwt.JwtManager
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.time.Duration
import java.time.Instant
import java.util.*

/**
 * Signs the logout tokens of OpenID Connect Back-Channel Logout 1.0, with the key id tokens are signed with.
 */
@Singleton
class LogoutTokenGenerator(
    @Inject private val jwtManager: JwtManager
) {

    /**
     * Sign a logout token for [token], issued now and expiring [EXPIRATION] later, under a `jti` of its own, as
     * §2.4 lists its claims.
     *
     * A new one is signed for every attempt to deliver [token]: a client checking for a repeated `jti` refuses a
     * token it has seen, and one signed once would expire during an outage longer than its `exp`.
     */
    suspend fun generateLogoutToken(token: QueuedLogoutToken): String {
        val issueDate = Instant.now()
        return jwtManager.create(JwtManager.PUBLIC_KEY, headers = mapOf("typ" to TYPE)) {
            jwtID(UUID.randomUUID().toString())
            audience(listOf(token.clientId))
            subject(token.subject)
            claim(OpenIdConnectClaimId.SID, token.sessionId)
            issueTime(Date.from(issueDate))
            expirationTime(Date.from(issueDate.plus(EXPIRATION)))
            claim(EVENTS, mapOf(BACKCHANNEL_LOGOUT_EVENT to emptyMap<String, Any>()))
        }
    }

    companion object {
        /**
         * The `typ` header §2.4 recommends, which keeps a logout token from being taken for another kind of JWT.
         */
        const val TYPE = "logout+jwt"

        const val EVENTS = "events"

        /**
         * The member of `events` saying the token is a logout token.
         */
        const val BACKCHANNEL_LOGOUT_EVENT = "http://schemas.openid.net/event/backchannel-logout"

        /**
         * How long a logout token is accepted, at the most §4 advises: "at most two minutes in the future".
         */
        val EXPIRATION: Duration = Duration.ofMinutes(2)
    }
}
