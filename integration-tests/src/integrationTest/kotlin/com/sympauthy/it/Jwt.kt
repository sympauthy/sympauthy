package com.sympauthy.it

import com.nimbusds.jose.JOSEObjectType
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.ECDSASigner
import com.nimbusds.jose.jwk.ECKey
import com.nimbusds.jose.util.Base64URL
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Date
import java.util.UUID

/**
 * The `at_hash` an id token must carry for [accessToken] — the left half of its SHA-256 digest, base64url-encoded
 * (OpenID Connect Core §3.1.3.6). SHA-256 is the hash of `es256`, the shipped default for
 * `advanced.jwt.public-alg`, which no scenario here overrides. A default moving to a 384- or 512-bit algorithm is
 * a change to this digest.
 */
fun expectedAtHash(accessToken: String): String {
    val digest = sha256(accessToken)
    return Base64URL.encode(digest.copyOf(digest.size / 2)).toString()
}

/**
 * A DPoP proof signed by [key] for a request of [method] to [url], carrying the hash of [accessToken] where the
 * request presents one (RFC 9449 §4.2).
 */
fun dpopProof(key: ECKey, method: String, url: String, accessToken: String? = null): String {
    val header = JWSHeader.Builder(JWSAlgorithm.ES256)
        .type(JOSEObjectType("dpop+jwt"))
        .jwk(key.toPublicJWK())
        .build()
    val claims = JWTClaimsSet.Builder()
        .jwtID(UUID.randomUUID().toString())
        .claim("htm", method)
        .claim("htu", url)
        .issueTime(Date())
        .apply { accessToken?.let { claim("ath", Base64URL.encode(sha256(it)).toString()) } }
        .build()
    return SignedJWT(header, claims).apply { sign(ECDSASigner(key)) }.serialize()
}

private fun sha256(value: String): ByteArray =
    MessageDigest.getInstance("SHA-256").digest(value.toByteArray(StandardCharsets.US_ASCII))
