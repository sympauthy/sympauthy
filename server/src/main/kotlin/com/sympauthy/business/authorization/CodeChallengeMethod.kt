package com.sympauthy.business.authorization

import java.security.MessageDigest
import java.util.*

enum class CodeChallengeMethod(val value: String) {
    S256("S256");

    /**
     * The challenge [codeVerifier] derives under this method, as RFC 7636 §4.2 defines it.
     */
    fun challengeOf(codeVerifier: String): String = when (this) {
        S256 -> {
            val hash = MessageDigest.getInstance("SHA-256").digest(codeVerifier.toByteArray(Charsets.US_ASCII))
            Base64.getUrlEncoder().withoutPadding().encodeToString(hash)
        }
    }

    companion object {
        fun fromValueOrNull(value: String?): CodeChallengeMethod? =
            value?.let { v -> entries.firstOrNull { it.value == v } }
    }
}
