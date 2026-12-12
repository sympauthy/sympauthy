package com.sympauthy.business.audit

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.securitycontext.ObservedPlace
import com.sympauthy.data.audit.AuditEventEntity
import io.micronaut.serde.ObjectMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.LocalDateTime
import java.util.*

/**
 * Reads back what [AuditEventMapper] writes, so the two are held to one document rather than each to a copy of it.
 */
class RecordedAuditEventMapperTest {

    private val writer = AuditEventMapper(ObjectMapper.getDefault(), "1.2.3")

    private val mapper = RecordedAuditEventMapper(ObjectMapper.getDefault())

    private val userId = UUID.randomUUID()

    private val adminId = UUID.randomUUID()

    private fun user(id: UUID, type: AuditUserType = AuditUserType.USER) =
        AuditUser(uid = id.toString(), name = "ada@example.com", type = type, hasMfa = false)

    private fun event(
        activity: AuditActivity = AuditActivity.LOGON,
        failure: AuditFailure? = null,
        user: AuditUser? = user(userId),
        actor: AuditActor? = null,
        place: ObservedPlace? = null
    ) = AuditEvent(
        id = UUID.randomUUID(),
        correlationId = UUID.randomUUID(),
        time = LocalDateTime.of(2026, 11, 10, 7, 41, 3),
        activity = activity,
        failure = failure,
        user = user,
        actor = actor,
        place = place,
        trace = null
    )

    private fun readBack(event: AuditEvent): RecordedAuditEvent =
        mapper.toRecordedAuditEvent(writer.toWrittenAuditEvent(event).entity)

    @Test
    fun `toRecordedAuditEvent - Read a failed sign-in against an account, with no actor`() {
        val written = event(
            failure = AuditFailure.INVALID_CREDENTIALS,
            place = ObservedPlace(ipAddress = "203.0.113.42", userAgent = null, geo = null)
        ).copy(service = AuditService("mobile", "Mobile"))

        val read = readBack(written)

        assertEquals(written.id, read.id)
        assertEquals(written.time, read.time)
        assertEquals(AuditActivity.LOGON, read.activity)
        assertEquals(AuditFailure.INVALID_CREDENTIALS, read.failure)
        assertEquals(AuditStatus.FAILURE, read.status)
        assertEquals(AuditSubject.User(userId), read.about)
        assertNull(read.actor)
        assertEquals("mobile", read.clientId)
        assertEquals("203.0.113.42", read.address)
    }

    @Test
    fun `toRecordedAuditEvent - Read a failed client authentication as about that client`() {
        val read = readBack(
            event(
                failure = AuditFailure.INVALID_CREDENTIALS,
                user = AuditUser(uid = "backend", name = null, type = AuditUserType.SERVICE, hasMfa = null)
            )
        )

        assertEquals(AuditSubject.Client("backend"), read.about)
    }

    @Test
    fun `toRecordedAuditEvent - Read an invitation event as about that invitation`() {
        val invitationId = UUID.randomUUID()

        val read = readBack(
            event(
                activity = AuditActivity.CREATE_ENTITY,
                user = null,
                actor = AuditActor(user = user(adminId, AuditUserType.ADMIN), application = null)
            ).copy(invitationId = invitationId)
        )

        assertEquals(AuditSubject.Invitation(invitationId), read.about)
        assertEquals(AuditStatus.SUCCESS, read.status)
    }

    @Test
    fun `toRecordedAuditEvent - Read every actor the actor table names`() {
        val actors = mapOf(
            AuditActor(user(userId), null) to AuditCause.Person(userId),
            AuditActor(user(userId), AuditApplication("web", "Web")) to AuditCause.PersonThroughClient(userId, "web"),
            AuditActor(user(adminId, AuditUserType.ADMIN), null) to AuditCause.Administrator(adminId),
            AuditActor(null, AuditApplication("web", "Web")) to AuditCause.Client("web"),
            AuditActor(null, AuditApplication(null, AuditUserResolver.SERVER_NAME)) to AuditCause.Server
        )

        actors.forEach { (actor, cause) ->
            assertEquals(cause, readBack(event(activity = AuditActivity.LOGOFF, actor = actor)).actor)
        }
    }

    @Test
    fun `toRecordedAuditEvent - Refuse an activity the server does not record`() {
        val entity = writer.toWrittenAuditEvent(event()).entity

        val thrown = assertThrows<BusinessException> {
            mapper.toRecordedAuditEvent(entity.copyWith(activity = "SHUTDOWN"))
        }

        assertEquals("mapper.audit_event.invalid_property", thrown.detailsId)
    }

    @Test
    fun `toRecordedAuditEvent - Refuse a document that does not read as an OCSF event`() {
        val entity = writer.toWrittenAuditEvent(event()).entity

        val thrown = assertThrows<BusinessException> {
            mapper.toRecordedAuditEvent(entity.copyWith(event = "{}"))
        }

        assertEquals("mapper.audit_event.invalid_property", thrown.detailsId)
    }

    private fun AuditEventEntity.copyWith(activity: String = this.activity, event: String = this.event) =
        AuditEventEntity(
            id = id,
            creationDate = creationDate,
            event = event,
            traceId = traceId,
            spanId = spanId,
            activity = activity,
            failure = failure,
            aboutUserId = aboutUserId,
            aboutClientId = aboutClientId,
            actorClientId = actorClientId,
            clientId = clientId,
            address = address
        )
}
