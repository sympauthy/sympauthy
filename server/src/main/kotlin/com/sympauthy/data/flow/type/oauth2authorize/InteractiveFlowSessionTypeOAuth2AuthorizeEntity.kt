package com.sympauthy.data.flow.type.oauth2authorize

import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.serde.annotation.Serdeable
import java.time.LocalDateTime
import java.util.*

@Serdeable
@MappedEntity("interactive_flow_session_type_oauth2_authorize")
class InteractiveFlowSessionTypeOAuth2AuthorizeEntity(
    @get:Id
    val sessionId: UUID,

    /**
     * Nullable because the record is also written for a refused authorize request, holding whatever was
     * known, where the client or the redirect URI could not be resolved. Both are present once the request
     * reaches the ongoing / completed path, and the mapper enforces that when it produces the non-null
     * model. [redirectUri] follows the same rule.
     */
    val clientId: String? = null,
    val redirectUri: String? = null,
    val requestedScopes: Array<String> = emptyArray(),
    val state: String? = null,
    val nonce: String? = null,
    val codeChallenge: String? = null,
    val codeChallengeMethod: String? = null,

    /**
     * The claim ids the `claims` request parameter named for the id token, and the ones it named for
     * `/userinfo`. Empty where the client sent no such parameter, and empty where it named no claim this
     * deployment enables: both are a request asking for no claim by name. Sanitized before they are
     * written, so a row holds claim ids and never a document — see `docs/design/claims.md`.
     */
    val requestedIdTokenClaims: Array<String> = emptyArray(),
    val requestedUserinfoClaims: Array<String> = emptyArray(),

    val invitationId: UUID? = null,

    /**
     * The `error` token of [com.sympauthy.business.oauth2.OAuth2ErrorCode] answering the refusal of the
     * authorize request this record holds, or null where the request was accepted.
     */
    val requestError: String? = null,

    /**
     * Whether the authorize request carried `prompt=consent`, which shows the consent page with every consentable
     * scope it asks for, those already consented included.
     */
    val consentPrompted: Boolean = false,

    /**
     * The `max_age` the authorize request carried, in seconds, or null where it carried none.
     */
    val maxAge: Long? = null,
    /**
     * Whether the authorize request carried `prompt=login`.
     */
    val loginPrompted: Boolean = false,
    /**
     * Whether the authorize request carried `prompt=select_account`.
     */
    val selectAccountPrompted: Boolean = false,

    /**
     * When the person proved a credential of the account this authorization is for, null until one has.
     * It is what every token this authorization produces states as `auth_time`; which credentials set it,
     * and why a second factor does not move it, is `docs/design/security.md`.
     */
    val authenticationDate: LocalDateTime? = null,
    /**
     * When this server saw the credential behind [authenticationDate] proven, null until one has. It is the same
     * moment but for a provider sign-in, which [authenticationDate] dates by the provider; the account's last
     * authentication moves to this one.
     */
    val credentialProvenDate: LocalDateTime? = null,
    /**
     * Identifier of the password proven at [authenticationDate], which the grant this authorization opens
     * records. Null where the credential proven was not a password, and until a reset's new password is
     * written as the flow completes.
     */
    val passwordId: UUID? = null,
    /**
     * Identifier of the passkey proven at [authenticationDate], which the grant this authorization opens records.
     * Null where the credential proven was not a passkey.
     */
    val passkeyId: UUID? = null,

    val consentedScopes: Array<String>? = null,
    val consentedAt: LocalDateTime? = null,
    val consentedBy: String? = null,

    val grantedScopes: Array<String>? = null,
    val grantedAt: LocalDateTime? = null,
    val grantedBy: String? = null,
)
