package com.sympauthy.business.flow.provider

import com.sympauthy.business.authorization.CodeChallengeMethod
import com.sympauthy.business.flow.InteractiveFlowSession
import java.time.LocalDateTime
import java.util.*

/**
 * The state of authorizing the user through a third-party provider, attached to an
 * [InteractiveFlowSession].
 *
 * Present only while the user is being authenticated through an external OAuth2 / OpenID Connect
 * provider. Keyed by [sessionId] and fetched via
 * [com.sympauthy.business.flow.provider.InteractiveFlowSessionProviderManager], never carried on the
 * session itself. Upserted when the user picks (or switches) the provider they authenticate with.
 */
data class InteractiveFlowSessionProvider(
    /**
     * Identifier of the [InteractiveFlowSession] this provider authorization state is attached to.
     */
    val sessionId: UUID,

    /**
     * The identifier of the third-party provider the user is authenticating with.
     */
    val providerId: String,

    /**
     * The random part (jti) of the nonce JWT sent to the OIDC provider in the authorization request.
     * Only the jti is stored; the full nonce JWT can be reconstructed using
     * [com.sympauthy.business.flow.provider.InteractiveFlowSessionProviderManager.buildProviderNonceOrNull].
     */
    val providerNonceJsonWebTokenId: UUID? = null,

    /**
     * The PKCE code verifier the challenge sent to the provider in the authorization request was derived from, under
     * [CodeChallengeMethod.S256], and which redeeming the code the provider sends back proves.
     */
    val providerCodeVerifier: String,

    /**
     * When the user was last sent to the provider: what the age of the authentication the provider states is
     * measured from, since the authorization request reached the provider then.
     */
    val redirectDate: LocalDateTime,
)
