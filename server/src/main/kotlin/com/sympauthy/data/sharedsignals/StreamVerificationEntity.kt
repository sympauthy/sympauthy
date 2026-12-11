package com.sympauthy.data.sharedsignals

import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.serde.annotation.Serdeable
import java.time.LocalDateTime

/**
 * The last verification event the client [clientId] asked of its stream that was accepted, at [requestDate] on the
 * database's clock: the one every instance measures the next request's interval from.
 */
@Serdeable
@MappedEntity("stream_verifications")
class StreamVerificationEntity(
    @Id
    val clientId: String,
    val requestDate: LocalDateTime
)
