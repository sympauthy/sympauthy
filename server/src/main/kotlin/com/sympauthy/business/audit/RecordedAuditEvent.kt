package com.sympauthy.business.audit

import java.time.LocalDateTime
import java.util.*

/**
 * A security event as the record holds it, read back for an administrator rather than for a SIEM: what happened,
 * how it ended, what it is about and who acted, without the rest of its OCSF event.
 */
data class RecordedAuditEvent(
    /**
     * The event's own id, OCSF's `metadata.uid`.
     */
    val id: UUID,
    val time: LocalDateTime,
    val activity: AuditActivity,
    /**
     * Why the event failed, null where it succeeded.
     */
    val failure: AuditFailure?,
    val about: AuditSubject,
    /**
     * Who acted, null on a failure: nobody has been proven to be anybody there.
     */
    val actor: AuditCause?,
    /**
     * The client an Authentication event concerns, null where it concerns the server or the event is of another
     * class.
     */
    val clientId: String?,
    /**
     * The address the request behind the event came from, null where none lay behind it.
     */
    val address: String?
) {

    val status: AuditStatus
        get() = if (failure == null) AuditStatus.SUCCESS else AuditStatus.FAILURE
}

/**
 * How a recorded event ended, as OCSF's `status` says it.
 */
enum class AuditStatus {
    SUCCESS,
    FAILURE
}

/**
 * What a recorded event is about: an account, a client failing to authenticate, or an invitation.
 */
sealed interface AuditSubject {

    data class User(val userId: UUID) : AuditSubject

    data class Client(val clientId: String) : AuditSubject

    data class Invitation(val invitationId: UUID) : AuditSubject
}
