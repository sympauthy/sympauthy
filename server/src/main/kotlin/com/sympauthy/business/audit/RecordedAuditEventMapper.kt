package com.sympauthy.business.audit

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.data.audit.AuditEventEntity
import io.micronaut.serde.ObjectMapper
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.io.IOException
import java.util.*

/**
 * Reads an event the record holds back as a [RecordedAuditEvent].
 *
 * What an event is about and how it ended are read off the columns the record is filtered by; who acted, and the
 * invitation an Entity Management event is about, off its OCSF document, read back as the [OcsfEvent]
 * [AuditEventMapper] wrote it as.
 */
@Singleton
class RecordedAuditEventMapper(
    @Inject private val objectMapper: ObjectMapper
) {

    fun toRecordedAuditEvent(entity: AuditEventEntity): RecordedAuditEvent {
        val document = try {
            objectMapper.readValue(entity.event, OcsfEvent::class.java)
        } catch (_: IOException) {
            null
        } ?: throw invalidProperty("event")
        return RecordedAuditEvent(
            id = entity.id,
            time = entity.creationDate,
            activity = AuditActivity.entries.firstOrNull { it.name == entity.activity }
                ?: throw invalidProperty("activity"),
            failure = entity.failure?.let { failure ->
                AuditFailure.entries.firstOrNull { it.name == failure } ?: throw invalidProperty("failure")
            },
            about = toSubject(entity, document),
            actor = document.actor?.let(::toCause),
            clientId = entity.clientId,
            address = entity.address
        )
    }

    private fun toSubject(entity: AuditEventEntity, document: OcsfEvent): AuditSubject = when {
        entity.aboutUserId != null -> AuditSubject.User(entity.aboutUserId)
        entity.aboutClientId != null -> AuditSubject.Client(entity.aboutClientId)
        else -> AuditSubject.Invitation(
            document.entity?.uid?.toUuidOrNull() ?: throw invalidProperty("event.entity.uid")
        )
    }

    /**
     * The cause [actor] names, as `docs/design/audit.md` tabulates it: an account with or without the client it acted
     * through, an administrator, a client alone, or the server, which is an application with no id.
     */
    private fun toCause(actor: OcsfActor): AuditCause {
        val user = actor.user
        val application = actor.application
        val clientId = application?.uid
        if (user == null) {
            return when {
                clientId != null -> AuditCause.Client(clientId)
                application != null -> AuditCause.Server
                else -> throw invalidProperty("event.actor")
            }
        }
        val userId = user.uid.toUuidOrNull() ?: throw invalidProperty("event.actor.user.uid")
        return when {
            user.typeId == AuditUserType.ADMIN.typeId -> AuditCause.Administrator(userId)
            clientId != null -> AuditCause.PersonThroughClient(userId, clientId)
            else -> AuditCause.Person(userId)
        }
    }

    private fun String.toUuidOrNull(): UUID? = try {
        UUID.fromString(this)
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun invalidProperty(property: String): BusinessException = internalBusinessExceptionOf(
        detailsId = "mapper.audit_event.invalid_property",
        values = arrayOf("property" to property)
    )
}
