package com.sympauthy.business.provider.openidconnect

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.jwk.source.JWKSourceBuilder
import com.nimbusds.jose.proc.JWSVerificationKeySelector
import com.nimbusds.jose.proc.SecurityContext
import com.nimbusds.jose.util.DefaultResourceRetriever
import com.nimbusds.jose.util.ResourceRetriever
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import com.nimbusds.jwt.proc.BadJWTException
import com.nimbusds.jwt.proc.DefaultJWTClaimsVerifier
import com.nimbusds.jwt.proc.DefaultJWTProcessor
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.jwt.HashAlgorithm
import com.sympauthy.business.provider.config.ProviderOpenIdConnectConfig
import com.sympauthy.platform.health.Condition
import com.sympauthy.platform.health.RefusedCallException
import com.sympauthy.platform.health.RemoteCallMonitor
import com.sympauthy.platform.remoteOutcome
import com.sympauthy.platform.telemetry.LibraryHttpCallTracer
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration

/**
 * Validates and extracts claims from ID tokens returned by OpenID Connect providers.
 *
 * Verification includes signature validation against the provider's JWKS, and standard claim checks:
 * issuer, audience, authorized party (if present), expiration, nonce (if provided) and access token hash (if present).
 *
 * The check itself is local. Only the fetch of the provider's key set leaves the process, and it is reported to
 * the provider's condition as a call of its own, and traced as one: the JWT library makes it outside the HTTP
 * client the framework instruments, so nothing else would show it.
 */
@Singleton
class ProviderIdTokenManager(
    @Inject private val remoteCallMonitor: RemoteCallMonitor,
    @Inject private val libraryHttpCallTracer: LibraryHttpCallTracer
) {

    /**
     * Verify [idTokenRaw] against [openIdConnectConfig] — its signature against the JWKS of the provider [providerId]
     * names, then its issuer, audience, authorized party and expiry — and return the claims it carries.
     *
     * [expectedNonce] is matched against the token's `nonce` claim, and passing one also makes that claim
     * required rather than optional. [accessToken] is the one from the same token response, and is read only to
     * check the `at_hash` claim when the provider sent one.
     *
     * The token comes from the provider's token response, so a token failing its check is the provider's failure,
     * and is internal: `provider.openid_connect.invalid_id_token`, or `provider.openid_connect.invalid_at_hash` for
     * a mismatching `at_hash`. A `nonce` that is missing or mismatching is checked only once the token has passed
     * the rest, and is not: the likely cause is a code the callback carried that was issued for another
     * authorization (OIDC Core §15.5.2), so it throws `provider.openid_connect.invalid_nonce` as the caller's
     * failure.
     *
     * The claims are returned as the token carries them, a claim set to `null` included.
     */
    suspend fun validateAndExtractClaims(
        providerId: String,
        openIdConnectConfig: ProviderOpenIdConnectConfig,
        idTokenRaw: String,
        accessToken: String,
        expectedNonce: String?
    ): Map<String, Any?> = withContext(Dispatchers.IO) {
        val (idToken, atHash) = try {
            val idToken = SignedJWT.parse(idTokenRaw)
            processorFor(providerId, openIdConnectConfig).process(idToken, null)
            idToken to idToken.jwtClaimsSet.getStringClaim("at_hash")
        } catch (e: Exception) {
            throw internalBusinessExceptionOf(
                "provider.openid_connect.invalid_id_token", e,
                "providerId" to providerId,
                "reason" to (e.message ?: "unknown")
            )
        }
        val claimsSet = idToken.jwtClaimsSet

        if (expectedNonce != null && claimsSet.getClaim("nonce") != expectedNonce) {
            throw businessExceptionOf(
                "provider.openid_connect.invalid_nonce",
                "providerId" to providerId
            )
        }

        // Validate at_hash if present (OIDC Core §3.1.3.8)
        atHash?.let { validateAtHash(it, accessToken, idToken.header.algorithm, providerId) }

        claimsSet.claims
    }

    /**
     * What verifies an id token of the provider [providerId] names: its signature against the key set
     * [openIdConnectConfig] points at, its issuer, its audience, its authorized party and its expiry.
     *
     * The audience must name the client [openIdConnectConfig] holds and no other party (OIDC Core §3.1.3.7, item 3):
     * the configuration trusts no party besides this server, and the JWT library accepts any audience naming the
     * client among others. An `azp` the token carries must name that client too (item 5), which the library does
     * not check.
     */
    private fun processorFor(
        providerId: String,
        openIdConnectConfig: ProviderOpenIdConnectConfig
    ): DefaultJWTProcessor<SecurityContext> {
        val jwkSource = JWKSourceBuilder
            .create<SecurityContext>(openIdConnectConfig.jwksUri.toURL(), keySetRetriever(providerId))
            .build()
        val clientId = openIdConnectConfig.clientId
        val exactMatchClaims = JWTClaimsSet.Builder()
            .issuer(openIdConnectConfig.issuer.toString())
            .build()

        return DefaultJWTProcessor<SecurityContext>().apply {
            jwsKeySelector = JWSVerificationKeySelector(SUPPORTED_ALGORITHMS, jwkSource)
            jwtClaimsSetVerifier = object : DefaultJWTClaimsVerifier<SecurityContext>(
                setOf(clientId),
                exactMatchClaims,
                setOf("sub", "iss", "aud", "exp", "iat"),
                emptySet()
            ) {
                override fun verify(claimsSet: JWTClaimsSet, context: SecurityContext?) {
                    super.verify(claimsSet, context)
                    val otherAudiences = claimsSet.audience.filter { it != clientId }
                    if (otherAudiences.isNotEmpty()) {
                        throw BadJWTException("JWT audience names parties other than the client: $otherAudiences")
                    }
                    val authorizedParty = claimsSet.getClaim(AUTHORIZED_PARTY)
                    if (authorizedParty != null && authorizedParty != clientId) {
                        throw BadJWTException("JWT authorized party is not the client: $authorizedParty")
                    }
                }
            }.apply { maxClockSkew = CLOCK_SKEW.seconds.toInt() }
        }
    }

    /**
     * Check that [atHash] is the `at_hash` of [accessToken] under [alg], the algorithm the id token carrying it
     * was signed with (OIDC Core §3.1.3.8), and throw `provider.openid_connect.invalid_at_hash` naming
     * [providerId] as an internal failure where it is not.
     *
     * An [alg] naming a digest [HashAlgorithm] does not know is one the provider chose and this server cannot
     * reproduce, so the claim goes unchecked rather than refused.
     */
    internal fun validateAtHash(atHash: String, accessToken: String, alg: JWSAlgorithm, providerId: String) {
        val hashAlgorithm = HashAlgorithm.ofOrNull(alg) ?: return
        if (atHash != hashAlgorithm.atHash(accessToken)) {
            throw internalBusinessExceptionOf(
                "provider.openid_connect.invalid_at_hash",
                "providerId" to providerId
            )
        }
    }

    /**
     * What fetches the key set of the provider [providerId] names for the JWT library, reporting each fetch as a
     * call to that provider's condition and tracing it as a client span under the request validating the id token.
     *
     * A fetch the provider's circuit breaker refuses throws the [IOException] a fetch that cannot connect throws, so
     * that the id token fails as it does when the provider cannot be reached.
     */
    private fun keySetRetriever(providerId: String): ResourceRetriever {
        val condition = Condition.Provider(providerId)
        return ResourceRetriever { url ->
            val delegate = StatusKeepingResourceRetriever()
            try {
                remoteCallMonitor.observeBlocking(condition, JWKS_OPERATION, Throwable::remoteOutcome) {
                    libraryHttpCallTracer.get(url, delegate::responseStatusOrNull) { delegate.retrieveResource(url) }
                }
            } catch (refused: RefusedCallException) {
                throw IOException(refused.message, refused)
            }
        }
    }

    /**
     * The JWT library's own retriever, keeping the connection of the one fetch it is made for so that the status
     * the provider answered with can be read once the fetch has ended, which the library reports only in a message.
     */
    private class StatusKeepingResourceRetriever : DefaultResourceRetriever(
        JWKSourceBuilder.DEFAULT_HTTP_CONNECT_TIMEOUT,
        JWKSourceBuilder.DEFAULT_HTTP_READ_TIMEOUT,
        JWKSourceBuilder.DEFAULT_HTTP_SIZE_LIMIT
    ) {
        private var connection: HttpURLConnection? = null

        override fun openHTTPConnection(url: URL): HttpURLConnection =
            super.openHTTPConnection(url).also { connection = it }

        /**
         * The status the provider answered with, or null where it answered none.
         *
         * Reading it after a fetch that could not connect does not connect again: the connection keeps the failure
         * and throws it back.
         */
        fun responseStatusOrNull(): Int? = connection
            ?.let { runCatching { it.responseCode }.getOrNull() }
            ?.takeIf { it > 0 }
    }

    companion object {
        /**
         * How far a provider's clock may stand from this server's: the allowance an id token's expiry and issue time
         * are checked with, and the one the moment it states the person authenticated at is read with.
         */
        val CLOCK_SKEW: Duration = Duration.ofSeconds(DefaultJWTClaimsVerifier.DEFAULT_MAX_CLOCK_SKEW_SECONDS.toLong())

        /**
         * The operation the fetch of a provider's key set is timed under.
         */
        private const val JWKS_OPERATION = "jwks"

        private const val AUTHORIZED_PARTY = "azp"

        private val SUPPORTED_ALGORITHMS = setOf(
            JWSAlgorithm.RS256,
            JWSAlgorithm.RS384,
            JWSAlgorithm.RS512,
            JWSAlgorithm.ES256,
            JWSAlgorithm.ES384,
            JWSAlgorithm.ES512,
            JWSAlgorithm.PS256,
            JWSAlgorithm.PS384,
            JWSAlgorithm.PS512
        )
    }
}
