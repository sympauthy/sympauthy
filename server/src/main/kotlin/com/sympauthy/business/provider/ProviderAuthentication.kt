package com.sympauthy.business.provider

import java.time.LocalDateTime

/**
 * What a provider's token response vouches for: the person it names, by the [claims] it asserts, and when they
 * authenticated at the provider.
 */
data class ProviderAuthentication(
    val claims: RawProviderClaims,
    /**
     * When the person last authenticated at the provider, as the `auth_time` of an id token whose signature this
     * server checked states it, OpenID Connect Core §2. Null where the provider states none, or states it in a token
     * this server could not check.
     */
    val authenticationDate: LocalDateTime?
)
