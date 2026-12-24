package com.sympauthy.business.grant

import com.sympauthy.business.MaybeExpirable
import com.sympauthy.business.authorization.RequestedClaims
import com.sympauthy.business.client.GrantType
import com.sympauthy.business.consent.ConsentedBy
import com.sympauthy.business.scope.granting.GrantedBy
import com.sympauthy.platform.telemetry.SpanReference
import java.time.LocalDateTime
import java.util.*

/**
 * What a client was allowed, which every token issued for it stands under. See `docs/design/grants.md`.
 */
data class Grant(
    val id: UUID,
    /**
     * User ID this grant was opened for. Null for a `client_credentials` grant, which no person is behind.
     */
    val userId: UUID?,
    val clientId: String,
    /**
     * Identifier of the audience this grant was opened for.
     */
    val audienceId: String,
    /**
     * The grant type this grant serves: [GrantType.AUTHORIZATION_CODE] for the one an authorization opens
     * before handing out its code, [GrantType.CLIENT_CREDENTIALS] or [GrantType.TOKEN_EXCHANGE].
     */
    val grantType: GrantType,
    /**
     * Grantable scopes granted through granting rules.
     */
    val grantedScopes: List<String>,
    /**
     * When the grantable scopes were granted.
     */
    val grantedAt: LocalDateTime?,
    /**
     * How the grantable scopes were granted (auto or rule).
     */
    val grantedBy: GrantedBy?,
    /**
     * Consentable scopes obtained through user consent.
     */
    val consentedScopes: List<String>,
    /**
     * When the consentable scopes were consented.
     */
    val consentedAt: LocalDateTime?,
    /**
     * How the consentable scopes were consented (auto or user).
     */
    val consentedBy: ConsentedBy?,
    /**
     * The consent this grant was opened under, which revoking revokes it and a refresh checks: the audience's for a
     * client that was first-party when the grant was opened, the client's own for one that was third-party. Null
     * where no person consented to anything for it, a `client_credentials` grant and an act-as grant.
     */
    val consentId: UUID? = null,
    /**
     * Client scopes for client_credentials flows.
     */
    val clientScopes: List<String>,
    /**
     * When the person this grant was opened for proved a credential of their account, in the flow the
     * authorization behind it came from. Stated as `auth_time` by every token under this grant.
     *
     * Null for a `client_credentials` grant and for a token exchange. Kept unchanged by every refresh; see
     * `docs/design/security.md`.
     */
    val authenticationDate: LocalDateTime?,
    /**
     * The claims the `claims` request parameter of the authorization behind this grant named, per OpenID
     * channel. [RequestedClaims.NONE] where no such request is behind the grant — a `client_credentials`
     * grant, a token exchange — and where the request named nothing. See `docs/design/claims.md`.
     */
    val requestedClaims: RequestedClaims,
    /**
     * Identifier of the interactive flow session this grant came from, kept after the session is collected.
     * See `docs/design/grants.md`.
     */
    val sessionId: UUID?,
    /**
     * The span of the request that started the interactive flow session this grant came from. Null where
     * that request was not traced, or where no session opened the grant. See `docs/design/telemetry.md`.
     */
    val sessionStartedBy: SpanReference? = null,
    /**
     * Identifier of the grant of the token a token exchange (RFC 8693) was given — the acting client's own
     * `client_credentials` grant. Present on an act-as grant, null otherwise.
     */
    val actorGrantId: UUID?,
    val creationDate: LocalDateTime,
    /**
     * When this grant can no longer be refreshed, as `auth.grant.expiration` set it — or, for an act-as
     * grant, when the token it was exchanged from expires, where that is earlier. Null where it has no
     * lifetime of its own. No token under it expires later.
     */
    override val expirationDate: LocalDateTime?,
    /** Date and time at which this grant was revoked, or null if still active. */
    val revokedAt: LocalDateTime?,
    /** Actor who revoked this grant, or null if still active. */
    val revokedBy: GrantRevokedBy?,
    /** Identifier of the user or admin who revoked this grant, or null if still active or not applicable. */
    val revokedById: UUID?
) : MaybeExpirable {
    /** Whether this grant has been revoked. */
    val revoked: Boolean get() = revokedAt != null

    /** All scopes combined (granted + consented + client) for JWT `scope` claim. */
    val allScopes: List<String> get() = grantedScopes + consentedScopes + clientScopes

    /**
     * The expiry of a token issued under this grant whose own lifetime ends at [tokenExpirationDate]: the
     * earlier of the two, since no token outlives the grant it was issued under. Null only where neither
     * ends.
     */
    fun getTokenExpirationDate(tokenExpirationDate: LocalDateTime?): LocalDateTime? {
        return listOfNotNull(tokenExpirationDate, expirationDate).minOrNull()
    }
}
