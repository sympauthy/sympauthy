package com.sympauthy.business.grant

import com.sympauthy.business.client.Client
import java.time.Duration

/**
 * The session a revoked grant gave [client], which the client is told was ended, and for how long it is worth telling:
 * [maxAge], until the grant would have lapsed on its own, or for ever where it is null.
 */
data class ToldSession(
    val client: Client,
    val maxAge: Duration?
)
