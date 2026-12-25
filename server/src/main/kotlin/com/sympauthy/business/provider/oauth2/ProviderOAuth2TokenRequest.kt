package com.sympauthy.business.provider.oauth2

import com.sympauthy.business.provider.config.ProviderOAuth2Config
import java.net.URI

/**
 * Business object containing all information to call the token endpoint and obtain access token from a third-party
 * provider.
 *
 * [codeVerifier] is the PKCE verifier the challenge of the authorization request was derived from, RFC 7636 §4.5.
 */
data class ProviderOAuth2TokenRequest(
    val oauth2: ProviderOAuth2Config,
    val authorizeCode: String,
    val redirectUri: URI,
    val codeVerifier: String
)
