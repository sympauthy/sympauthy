package com.sympauthy.data.validationcode

import io.micronaut.data.annotation.GeneratedValue
import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.serde.annotation.Serdeable
import java.time.LocalDateTime
import java.util.*

@Serdeable
@MappedEntity("validation_codes")
class ValidationCodeEntity(
    val code: String,
    val userId: UUID,
    val media: String,
    val reasons: Array<String>,
    val recipient: String,
    val sessionId: UUID,

    val creationDate: LocalDateTime,
    val resendDate: LocalDateTime?,
    val validationDate: LocalDateTime? = null,
    val expirationDate: LocalDateTime
) {
    @Id
    @GeneratedValue
    var id: UUID? = null
}
