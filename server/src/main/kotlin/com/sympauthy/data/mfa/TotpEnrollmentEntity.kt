package com.sympauthy.data.mfa

import com.sympauthy.data.SessionScoped
import io.micronaut.data.annotation.GeneratedValue
import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.serde.annotation.Serdeable
import java.time.LocalDateTime
import java.util.*

@Serdeable
@MappedEntity("totp_enrollments")
class TotpEnrollmentEntity(
    val userId: UUID,
    val secret: ByteArray,
    val creationDate: LocalDateTime,
    val confirmedDate: LocalDateTime?,
    /**
     * Identifier of the interactive flow session the enrollment is waiting to be confirmed in, cleared when it is
     * confirmed. Unrelated to [sessionId], which says whether the account it belongs to exists yet.
     */
    val enrollingSessionId: UUID?,
    override val sessionId: UUID?
) : SessionScoped {
    @Id
    @GeneratedValue
    var id: UUID? = null
}
