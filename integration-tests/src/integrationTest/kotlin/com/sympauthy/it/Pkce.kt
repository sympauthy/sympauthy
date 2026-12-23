package com.sympauthy.it

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** A PKCE verifier and its S256 challenge. */
data class Pkce(val verifier: String, val challenge: String, val method: String = "S256")

/** A PKCE verifier/challenge pair (S256), matching what a public client must send. */
fun generatePkce(): Pkce {
    val verifier = base64Url(ByteArray(32).also { SecureRandom().nextBytes(it) })
    val challenge = base64Url(
        MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.US_ASCII)),
    )
    return Pkce(verifier, challenge)
}

private fun base64Url(bytes: ByteArray): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
