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
 *
 * **The columns after them copy out of the body what the administration API filters and searches the record on**,
 * so its criteria reach the database rather than every body being read to answer them. Each is written once, with
 * the body, and says what the body says. None of them is a foreign key: an event names an account or a client
 * rather than belonging to it, and outlives a client the configuration stops declaring.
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
    val spanId: String?,
    /**
     * The name of the event's `AuditActivity`.
     */
    val activity: String,
    /**
     * The name of the `AuditFailure` the event failed for, null where it succeeded.
     */
    val failure: String?,
    /**
     * The account the event is about, null for a client's event and an invitation's.
     */
    val aboutUserId: UUID?,
    /**
     * The client a failed client authentication is about, null for every other event.
     */
    val aboutClientId: String?,
    /**
     * The client that acted, alone or for a person, null where none did or the event failed.
     */
    val actorClientId: String?,
    /**
     * The client an Authentication event concerns, null where it concerns the server or the event is of another
     * class.
     */
    val clientId: String?,
    /**
     * The address the request behind the event came from, null where none lay behind it.
     */
    val address: String?
)
