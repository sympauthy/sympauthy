package com.sympauthy.business.provider

import com.sympauthy.business.authorization.CodeChallengeMethod
import com.sympauthy.business.provider.config.ProviderOpenIdConnectConfig
import io.micronaut.http.uri.UriBuilder
import java.net.URI
import java.time.Duration

/**
 * Contains all the information required to generate the URI where the user must be redirected to initiate
 * an authentication to a third-party OpenID Connect provider.
 *
 * [maxAge] and [prompt] are what the client's own authorization request asks of the person's authentication, passed
 * on to the provider, OpenID Connect Core §3.1.2.1: neither is sent where it asks nothing. A [maxAge] sent asks for
 * `auth_time` as an essential claim too, OpenID Connect Core §5.5: §3.1.2.1 already has the provider state it then,
 * and some providers state it only where the `claims` parameter asks.
 *
 * [codeChallenge] is the PKCE challenge, RFC 7636 §4.3, always derived under [CodeChallengeMethod.S256].
 */
data class ProviderOpenIdConnectAuthorizationRedirect(
    val openIdConnect: ProviderOpenIdConnectConfig,
    val responseType: String,
    val state: String?,
    val redirectUri: URI?,
    val codeChallenge: String,
    val nonce: String,
    val maxAge: Duration? = null,
    val prompt: List<String> = emptyList(),
) {

    fun build(): URI {
        val builder = UriBuilder.of(openIdConnect.authorizationUri)
        responseType.let { builder.queryParam("response_type", it) }
        openIdConnect.clientId.let { builder.queryParam("client_id", it) }
        openIdConnect.scopes.joinToString(" ").let { builder.queryParam("scope", it) }
        state?.let { builder.queryParam("state", it) }
        redirectUri?.toString()?.let { builder.queryParam("redirect_uri", it) }
        builder.queryParam("code_challenge", codeChallenge)
        builder.queryParam("code_challenge_method", CodeChallengeMethod.S256.value)
        builder.queryParam("nonce", nonce)
        maxAge?.let {
            builder.queryParam("max_age", it.seconds)
            builder.queryParam("claims", AUTH_TIME_CLAIMS_REQUEST)
        }
        prompt.takeIf { it.isNotEmpty() }?.let { builder.queryParam("prompt", it.joinToString(" ")) }
        return builder.build()
    }

    companion object {
        /**
         * The `claims` parameter asking the id token for `auth_time` as an essential claim.
         */
        const val AUTH_TIME_CLAIMS_REQUEST = """{"id_token":{"auth_time":{"essential":true}}}"""
    }
}
