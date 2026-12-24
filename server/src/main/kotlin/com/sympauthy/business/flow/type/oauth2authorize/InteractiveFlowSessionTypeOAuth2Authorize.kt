package com.sympauthy.business.flow.type.oauth2authorize

import com.sympauthy.business.authorization.CodeChallengeMethod
import com.sympauthy.business.authorization.RequestedClaims
import com.sympauthy.business.consent.ConsentedBy
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowType
import com.sympauthy.business.oauth2.OAuth2ErrorCode
import com.sympauthy.business.scope.granting.GrantedBy
import java.time.Duration
import java.time.LocalDateTime
import java.util.*

/**
 * The client's OAuth2 request context attached to an [InteractiveFlowSession] whose
 * [InteractiveFlowSession.flowType] is [InteractiveFlowType.OAUTH2_AUTHORIZE].
 *
 * Holds the parameters the client provided to the authorize endpoint, plus the consent and grant decisions taken during
 * the flow. Keyed by [sessionId] and fetched via
 * [com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager], never carried
 * on the session itself.
 */
data class InteractiveFlowSessionTypeOAuth2Authorize(
    /**
     * Identifier of the [InteractiveFlowSession] this OAuth2 request context is attached to.
     */
    val sessionId: UUID,

    /**
     * The identifier of the client that initiated the authentication.
     *
     * @see <a href="https://datatracker.ietf.org/doc/html/rfc6749#section-2.2">Client identifier</a>
     */
    val clientId: String,

    /**
     * The URI where we must redirect the user once the authentication flow is finished.
     */
    val redirectUri: String,

    /**
     * Sanitized scopes requested by the client.
     * Un-allowed and invalid scopes have already been filtered out.
     *
     * @see <a href="https://datatracker.ietf.org/doc/html/rfc6749#section-3.3">Scope</a>
     */
    val requestedScopes: List<String>,

    /**
     * The claims the client named in the `claims` request parameter, per OpenID channel.
     *
     * Sanitized the way [requestedScopes] is: names matching no enabled claim have already been filtered
     * out. [RequestedClaims.NONE] where the client sent no such parameter.
     *
     * Part of what the authorization records, like [consentedScopes], and kept by the grant it opens; see
     * `docs/design/claims.md`.
     */
    val requestedClaims: RequestedClaims = RequestedClaims.NONE,

    /**
     * The state passed by the client to the authorize endpoint.
     */
    val state: String? = null,

    /**
     * The nonce passed by the client to the authorize endpoint.
     */
    val nonce: String? = null,

    /**
     * The PKCE code challenge provided during authorization (RFC 7636).
     */
    val codeChallenge: String? = null,

    /**
     * The PKCE code challenge method used (RFC 7636).
     */
    val codeChallengeMethod: CodeChallengeMethod? = null,

    /**
     * The identifier of the invitation used to initiate this authorization.
     * Null if the authorization was not initiated via an invitation.
     */
    val invitationId: UUID? = null,

    /**
     * The error answering the refusal of the client's request itself, decided where the authorize endpoint
     * refused one of its parameters, or null where it accepted them. A session failing once the end-user was
     * going through the flow leaves it null: why it failed is not the client's to correct.
     *
     * @see <a href="https://datatracker.ietf.org/doc/html/rfc6749#section-4.1.2.1">Error response</a>
     */
    val requestError: OAuth2ErrorCode? = null,

    /**
     * Whether the request carried `prompt=consent`, which shows the consent page with every consentable scope in
     * [consentedScopes], those already consented included, whatever the client's audience decides.
     */
    val consentPrompted: Boolean = false,

    /**
     * The `max_age` the request carried: the oldest authentication it accepts, OpenID Connect Core §3.1.2.1. Null
     * where it carried none.
     */
    val maxAge: Duration? = null,

    /**
     * Whether the request carried `prompt=login`, which asks the end-user to authenticate again.
     */
    val loginPrompted: Boolean = false,

    /**
     * Whether the request carried `prompt=select_account`, which asks the end-user to choose an account.
     */
    val selectAccountPrompted: Boolean = false,

    /**
     * When the end-user proved a credential of the account this authorization is for: a password checked,
     * a third-party provider's sign-in resolved to the account, dated by the provider where it states when, the
     * account created at sign-up, or a code proving a password reset. Null until one has been proven.
     *
     * Every token under the grant this authorization opens states it as `auth_time`; see
     * `docs/design/security.md`.
     */
    val authenticationDate: LocalDateTime? = null,

    /**
     * When this server saw the credential behind [authenticationDate] proven: the same moment, but for a third-party
     * provider's sign-in, where [authenticationDate] is the provider's own date and this is its callback. The
     * account's last authentication moves to it, since the end-user was present here then; see
     * `docs/design/security.md`. Null until a credential has been proven.
     */
    val credentialProvenDate: LocalDateTime? = null,

    /**
     * Identifier of the password proven at [authenticationDate], which the grant this authorization opens records
     * so that replacing the password revokes it. Null where the credential proven was not a password, and until a
     * reset's new password is written as the session completes.
     */
    val passwordId: UUID? = null,

    /**
     * Identifier of the passkey proven at [authenticationDate], which the grant this authorization opens records so
     * that removing the passkey revokes it. Null where the credential proven was not a passkey.
     */
    val passkeyId: UUID? = null,

    /**
     * The consentable scopes the request asks for, which the authorization consents to once its consent step is
     * settled: the end-user accepts every one the consent page asks about, or leaves. Null where the request was
     * refused.
     */
    val consentedScopes: List<String>? = null,

    /**
     * When the consentable scopes were recorded in the end-user's consent, as the session completed. Null until then.
     */
    val consentedAt: LocalDateTime? = null,

    /**
     * How the consentable scopes were consented, decided as the session completes: [ConsentedBy.USER] where the
     * end-user gave every one of them on a consent page, this one or an earlier one, and [ConsentedBy.AUTO]
     * otherwise. Null until then.
     */
    val consentedBy: ConsentedBy? = null,

    /**
     * Grantable scopes that were granted to the user through granting rules during the authorization process.
     */
    val grantedScopes: List<String>? = null,

    /**
     * When the grantable scopes were granted.
     */
    val grantedAt: LocalDateTime? = null,

    /**
     * How the grantable scopes were granted (auto or rule).
     */
    val grantedBy: GrantedBy? = null,
) {

    /**
     * The oldest authentication this request accepts from a credential proven elsewhere than on this server's own
     * pages, a third-party provider's: none at all where it carried `prompt=login`, [maxAge] otherwise, and null where
     * it asked for neither. See `docs/design/security.md`.
     */
    val authenticationMaxAge: Duration?
        get() = if (loginPrompted) Duration.ZERO else maxAge
}
