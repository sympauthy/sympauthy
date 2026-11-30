package com.sympauthy.business.jwt.model

data class DecodedJwt(
    val id: String?,
    val subject: String?,
    val keyId: String?,
    val issuer: String? = null,
    val audience: List<String> = emptyList(),
    /**
     * The `sid` the token claims, which only an id token carries.
     */
    val sessionId: String? = null
)
