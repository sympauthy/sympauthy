package com.sympauthy.data.grant

import io.micronaut.core.annotation.Introspected
import java.time.LocalDateTime
import java.util.*

/**
 * How long what was issued under the grant [grantId] lives: how many tokens it holds, the latest expiry among those
 * that expire and how many do not, and the latest expiry among its authorization codes, null where it holds none.
 */
@Introspected
data class GrantLifetimeEntity(
    val grantId: UUID,
    val tokenCount: Long,
    val latestTokenExpirationDate: LocalDateTime?,
    val unexpiringTokenCount: Long,
    val latestCodeExpirationDate: LocalDateTime?
)
