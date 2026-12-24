package com.sympauthy.business.provider

import com.jayway.jsonpath.JsonPath
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.provider.config.ProviderOpenIdConnectConfig
import com.sympauthy.business.provider.oauth2.ProviderOAuth2Tokens
import com.sympauthy.business.provider.openidconnect.ProviderIdTokenClaimsExtractor
import com.sympauthy.business.provider.openidconnect.ProviderIdTokenManager
import com.sympauthy.client.UserInfoEndpointClient
import com.sympauthy.platform.health.Condition
import com.sympauthy.platform.health.RemoteCallMonitor
import com.sympauthy.platform.remoteErrorType
import com.sympauthy.platform.remoteOutcome
import com.sympauthy.platform.remoteResponseOrNull
import com.sympauthy.platform.telemetry.Outcome
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.CancellationException

/**
 * Resolves the [ProviderAuthentication] a provider's token response vouches for.
 *
 * Claims are extracted from the first available source:
 * 1. The ID token, if present in the token response.
 * 2. The userinfo endpoint, if configured for the provider.
 *
 * When the person authenticated is read from the ID token alone, and only where its signature was checked.
 */
@Singleton
class ProviderClaimsResolver(
    @Inject private val providerIdTokenManager: ProviderIdTokenManager,
    @Inject private val providerIdTokenClaimsExtractor: ProviderIdTokenClaimsExtractor,
    @Inject private val userInfoEndpointClient: UserInfoEndpointClient,
    @Inject private val remoteCallMonitor: RemoteCallMonitor,
) {

    /**
     * Resolve the [ProviderAuthentication] the [tokens] the [provider] has just issued vouch for.
     *
     * If the token response contains an ID token, claims are extracted from it and the userinfo endpoint
     * is not called. Otherwise, the userinfo endpoint is used as a fallback.
     *
     * [expectedNonce] is matched against the ID token's `nonce` claim, so it is read on the first of those two
     * paths only — a provider that answered without an ID token has nothing to match it against.
     *
     * Throws `provider.openid_connect.invalid_id_token` where the ID token cannot be read: one failing its
     * validation for an OpenID Connect provider, or one that is not a JWS for any other.
     * Throws `provider.openid_connect.invalid_nonce` where a valid ID token does not carry [expectedNonce], and
     * `provider.openid_connect.invalid_at_hash` where its `at_hash` is not that of the access token beside it.
     * Throws `provider.user_info.not_configured` where the provider answered without an ID token and has no
     * userinfo endpoint, and `provider.user_info.failed` where the userinfo endpoint cannot be reached, does not
     * answer in time or answers with an error status or with something that is not a JSON object.
     * Throws `provider.user_info.missing_subject` where neither names the person by a subject.
     */
    suspend fun resolveAuthentication(
        provider: EnabledProvider,
        tokens: ProviderOAuth2Tokens,
        expectedNonce: String? = null
    ): ProviderAuthentication {
        return resolveIdTokenAuthenticationOrNull(provider, tokens, expectedNonce)
            ?: ProviderAuthentication(claims = resolveUserInfoClaims(provider, tokens), authenticationDate = null)
    }

    private suspend fun resolveIdTokenAuthenticationOrNull(
        provider: EnabledProvider,
        tokens: ProviderOAuth2Tokens,
        expectedNonce: String?
    ): ProviderAuthentication? {
        val idTokenRaw = tokens.idToken ?: return null
        val openIdConnectConfig = provider.auth as? ProviderOpenIdConnectConfig

        val idTokenClaims = if (openIdConnectConfig != null) {
            providerIdTokenManager.validateAndExtractClaims(
                providerId = provider.id,
                openIdConnectConfig = openIdConnectConfig,
                idTokenRaw = idTokenRaw,
                accessToken = tokens.accessToken,
                expectedNonce = expectedNonce
            )
        } else {
            // For OAuth2 providers that unexpectedly return an ID token,
            // we still extract claims but skip signature validation.
            providerIdTokenClaimsExtractor.decodeClaimsWithoutValidation(provider.id, idTokenRaw)
        }

        return ProviderAuthentication(
            claims = providerIdTokenClaimsExtractor.extractClaims(provider.id, idTokenClaims),
            authenticationDate = openIdConnectConfig?.let {
                providerIdTokenClaimsExtractor.extractAuthenticationDateOrNull(idTokenClaims)
            }
        )
    }

    private suspend fun resolveUserInfoClaims(
        provider: EnabledProvider,
        tokens: ProviderOAuth2Tokens
    ): RawProviderClaims {
        val userInfo = provider.userInfo
            ?: throw businessExceptionOf("provider.user_info.not_configured", "providerId" to provider.id)

        val rawUserInfoMap = try {
            remoteCallMonitor.observe(
                Condition.Provider(provider.id), "user_info", Throwable::userInfoOutcome
            ) {
                userInfoEndpointClient.fetchUserInfo(
                    userInfoConfig = userInfo,
                    credentials = tokens
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            throw internalBusinessExceptionOf("provider.user_info.failed", e, "providerId" to provider.id)
        }

        val document = JsonPath.parse(rawUserInfoMap)
        return userInfo.paths.entries
            .fold(RawProviderClaimsBuilder()) { builder, (pathKey, path) ->
                builder.withUserInfo(document, pathKey, path)
            }
            .build(provider)
    }
}

/**
 * How a call to the userinfo endpoint that ended in this failure is recorded. Unlike [remoteOutcome], it holds a
 * `4xx` as an outage: the access token the provider has just issued is all the call sends, so a refusal is the
 * provider failing as much as an outage is.
 */
private fun Throwable.userInfoOutcome(): Outcome {
    return when (remoteResponseOrNull()?.code()) {
        in 400..499 -> Outcome.Error(remoteErrorType())
        else -> remoteOutcome()
    }
}
