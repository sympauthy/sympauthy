package com.sympauthy.data.audit

import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.data.annotation.MappedProperty
import io.micronaut.data.model.DataType
import io.micronaut.serde.annotation.Serdeable
import java.time.LocalDateTime
import java.util.*

/**
 * A security event the server recorded, kept until `audit.retention` has passed since [creationDate].
 *
 * [id] is the event's own, which its OCSF body carries as `metadata.uid`; it is drawn by the server rather than the
 * database, since the body is written with it. [event] is that OCSF event, written and read as text. [traceId] and
 * [spanId] are the request's the event came from, null where none lay behind it: they are carried beside the body
 * rather than in it, for the log record that exports it.
 */
@Serdeable
@MappedEntity("audit_events")
class AuditEventEntity(
    @Id
    val id: UUID,
    val creationDate: LocalDateTime,
    @MappedProperty(type = DataType.JSON)
    val event: String,
    val traceId: String?,
    val spanId: String?
)
