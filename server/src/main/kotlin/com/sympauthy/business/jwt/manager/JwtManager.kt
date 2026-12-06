package com.sympauthy.business.jwt.manager

import com.nimbusds.jose.JOSEException
import com.nimbusds.jose.JOSEObjectType
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import com.sympauthy.business.claim.model.OpenIdConnectClaimId
import com.sympauthy.business.jwt.exception.InvalidJwtException
import com.sympauthy.business.jwt.model.DecodedJwt
import com.sympauthy.business.jwt.model.JwtSigningConfig
import com.sympauthy.business.key.manager.CryptoKeysManager
import com.sympauthy.config.advanced.AdvancedConfig
import com.sympauthy.config.advanced.orThrow
import com.sympauthy.config.auth.AuthConfig
import com.sympauthy.config.auth.orThrow
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.text.ParseException
import java.util.*

/**
 * Manager in charge of all JSON web token issued by this server, it includes:
 * - creating the JWT.
 * - parsing JWT and verifying the signature.
 */
@Singleton
class JwtManager(
    @Inject private val keyManager: CryptoKeysManager,
    @Inject private val advancedConfig: AdvancedConfig,
    @Inject private val authConfig: AuthConfig,
) {

    /**
     * Sign a token with the key named [name], stating the claims [block] builds.
     *
     * The key is loaded before [block] runs, and [block] may suspend.
     */
    suspend fun create(
        name: String,
        headers: Map<String, Any> = emptyMap(),
        block: suspend JWTClaimsSet.Builder.() -> Unit
    ): String {
        val signingConfig = getSigningConfig(name)

        val claimsSet = JWTClaimsSet.Builder().apply {
            issuer(authConfig.orThrow().issuer)
            block(this)
        }.build()

        val headerBuilder = JWSHeader.Builder(signingConfig.algorithm)
            .keyID(signingConfig.keyId)
        val typ = headers["typ"] as? String
        if (typ != null) {
            headerBuilder.type(JOSEObjectType(typ))
        }

        val signedJwt = SignedJWT(headerBuilder.build(), claimsSet)
        signedJwt.sign(signingConfig.signer)
        return signedJwt.serialize()
    }

    /**
     * Decode the [token] and return its claims, having checked that it parses, that it was signed by the key
     * registered under [name], and that it has not expired. A token failing any of those three throws an
     * [InvalidJwtException] carrying the code that says which: `jwt.malformed`, `jwt.invalid_signature` or
     * `jwt.expired`.
     *
     * [acceptExpired] skips the last check. A caller passes true only for a token presented to name what it was
     * issued for, which grants nothing, and never for one that authenticates its bearer.
     *
     * Every other failure this call can raise — the signing key named [name] not loading above all — is the
     * server's and travels out as itself.
     */
    suspend fun decodeAndVerify(
        name: String,
        token: String,
        acceptExpired: Boolean = false
    ): DecodedJwt {
        val signedJwt = try {
            SignedJWT.parse(token)
        } catch (e: ParseException) {
            throw InvalidJwtException(
                detailsId = "jwt.malformed",
                throwable = e
            )
        }

        val signingConfig = getSigningConfig(name)
        val verified = try {
            signedJwt.verify(signingConfig.verifier)
        } catch (e: JOSEException) {
            throw InvalidJwtException(
                detailsId = "jwt.invalid_signature",
                throwable = e
            )
        }

        if (!verified) {
            throw InvalidJwtException(detailsId = "jwt.invalid_signature")
        }

        val claimsSet = signedJwt.jwtClaimsSet
        if (!acceptExpired && claimsSet.expirationTime != null && claimsSet.expirationTime.before(Date())) {
            throw InvalidJwtException(detailsId = "jwt.expired")
        }

        return DecodedJwt(
            id = claimsSet.jwtid,
            subject = claimsSet.subject,
            keyId = signedJwt.header.keyID,
            issuer = claimsSet.issuer,
            audience = claimsSet.audience.orEmpty(),
            sessionId = claimsSet.getClaim(OpenIdConnectClaimId.SID) as? String
        )
    }

    suspend fun decodeAndVerifyOrNull(name: String, token: String) = try {
        decodeAndVerify(name, token)
    } catch (_: InvalidJwtException) {
        null
    }

    /**
     * Return the key ID embedded in the [token] header without verifying the signature, or null if the token
     * is malformed or carries no key ID.
     */
    fun getKeyIdOrNull(token: String): String? {
        return try {
            SignedJWT.parse(token).header.keyID
        } catch (e: ParseException) {
            null
        }
    }

    /**
     * Return the key set containing the public keys used to verify access tokens and id tokens.
     *
     * The key set only includes the public keys as the private keys must remain known only by the authorization server.
     */
    suspend fun getPublicKeySet(): JWKSet {
        val config = advancedConfig.orThrow()

        val idTokenAlgorithm = config.publicJwtAlgorithm
        val idTokenKeys = keyManager.getKey(PUBLIC_KEY, idTokenAlgorithm.keyAlgorithm)
        val idTokenPublicKey = idTokenAlgorithm.keyAlgorithm.impl.serializePublicKey(idTokenKeys)

        val accessTokenAlgorithm = config.accessJwtAlgorithm
        val accessTokenKeys = keyManager.getKey(ACCESS_KEY, accessTokenAlgorithm.keyAlgorithm)
        val accessTokenPublicKey = accessTokenAlgorithm.keyAlgorithm.impl.serializePublicKey(accessTokenKeys)

        return JWKSet(listOf(idTokenPublicKey, accessTokenPublicKey))
    }

    /**
     * Return the [JwtSigningConfig] initialized with the signing key named [name].
     *
     * If the key does not exist in the database or has not been configured in the application.yml,
     * then it will be generated according to the key generation strategy.
     */
    suspend fun getSigningConfig(name: String): JwtSigningConfig {
        val config = advancedConfig.orThrow()
        val algorithm = when (name) {
            PUBLIC_KEY -> config.publicJwtAlgorithm
            ACCESS_KEY -> config.accessJwtAlgorithm
            else -> config.privateJwtAlgorithm
        }
        val key = keyManager.getKey(name, algorithm.keyAlgorithm)
        return algorithm.impl.initializeWithKeys(key)
    }

    companion object {
        /**
         * Name of the public key used to sign id tokens.
         */
        const val PUBLIC_KEY = "public"

        /**
         * Name of the public key used to sign access tokens.
         */
        const val ACCESS_KEY = "access"

        /**
         * Name of key used to sign refresh tokens.
         * Unlike the one for access and id tokens, this one is kept secret.
         */
        const val REFRESH_KEY = "refresh"
    }
}
