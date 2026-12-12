package com.sympauthy.api.admin.audit

import com.sympauthy.api.admin.client.AdminClientResourceMapper
import com.sympauthy.api.admin.receiver.AdminReceiverResourceMapper
import com.sympauthy.api.admin.user.AdminUserResourceMapper
import com.sympauthy.business.audit.AuditActivity
import com.sympauthy.business.audit.AuditCause
import com.sympauthy.business.audit.AuditFailure
import com.sympauthy.business.audit.AuditSubject
import com.sympauthy.business.audit.RecordedAuditEvent
import com.sympauthy.business.claim.CollectedClaim
import com.sympauthy.business.claim.EnabledClaim
import com.sympauthy.business.client.ClientReference
import com.sympauthy.business.collection.AuditEventCollectionManager.AuditEventWithReferences
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserStatus
import com.sympauthy.business.user.UserWithIdentifierClaims
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.util.*

class AdminAuditEventResourceMapperTest {

    private val mapper = AdminAuditEventResourceMapper(
        AdminUserResourceMapper(), AdminClientResourceMapper(AdminReceiverResourceMapper())
    )

    private val time = LocalDateTime.of(2026, 11, 10, 7, 41, 3)

    private val anaId = UUID.randomUUID()

    private val ana = UserWithIdentifierClaims(
        user = User(id = anaId, status = UserStatus.ENABLED, creationDate = time, sessionId = null),
        identifierClaims = listOf(
            mockk<CollectedClaim> {
                every { claim } returns mockk<EnabledClaim> { every { id } returns "email" }
                every { value } returns "ana@example.com"
            }
        )
    )

    private fun event(
        failure: AuditFailure? = null,
        about: AuditSubject = AuditSubject.User(anaId),
        actor: AuditCause? = null
    ) = RecordedAuditEvent(
        id = UUID.randomUUID(),
        time = time,
        activity = AuditActivity.LOGON,
        failure = failure,
        about = about,
        actor = actor,
        clientId = "mobile",
        address = "203.0.113.42"
    )

    private fun withReferences(
        event: RecordedAuditEvent,
        aboutUser: UserWithIdentifierClaims? = null,
        aboutClient: ClientReference? = null,
        actorUser: UserWithIdentifierClaims? = null,
        actorClient: ClientReference? = null
    ) = AuditEventWithReferences(
        event = event,
        aboutUser = aboutUser,
        aboutClient = aboutClient,
        actorUser = actorUser,
        actorClient = actorClient,
        client = ClientReference("mobile", "Mobile app")
    )

    @Test
    fun `toResource - Publish a refused sign-in with its reason, the account embedded and no actor`() {
        val refused = event(failure = AuditFailure.INVALID_CREDENTIALS)

        val resource = mapper.toResource(withReferences(refused, aboutUser = ana))

        assertEquals(refused.id, resource.id)
        assertEquals(time, resource.time)
        assertEquals("authentication.logon", resource.type)
        assertEquals("failure", resource.status)
        assertEquals("INVALID_CREDENTIALS", resource.reason)
        assertEquals("user", resource.about.kind)
        assertEquals(anaId.toString(), resource.about.id)
        assertEquals(mapOf("email" to "ana@example.com"), resource.about.user?.claims)
        assertNull(resource.about.user?.lastAuthenticatedAt)
        assertNull(resource.actor)
        assertEquals("Mobile app", resource.client?.displayName)
        assertEquals("203.0.113.42", resource.address)
    }

    @Test
    fun `toResource - Publish no reason on a success, nor on a failure the record gives none`() {
        assertNull(mapper.toResource(withReferences(event())).reason)
        assertNull(mapper.toResource(withReferences(event(failure = AuditFailure.OTHER))).reason)
    }

    @Test
    fun `toResource - Publish a client that failed to authenticate as what the event is about`() {
        val resource = mapper.toResource(
            withReferences(
                event(failure = AuditFailure.INVALID_CREDENTIALS, about = AuditSubject.Client("backend")),
                aboutClient = ClientReference("backend", "Backend")
            )
        )

        assertEquals("client", resource.about.kind)
        assertEquals("backend", resource.about.id)
        assertEquals("Backend", resource.about.displayName)
        assertNull(resource.about.user)
    }

    @Test
    fun `toResource - Publish a person acting through a client as both`() {
        val resource = mapper.toResource(
            withReferences(
                event(actor = AuditCause.PersonThroughClient(anaId, "mobile")),
                actorUser = ana,
                actorClient = ClientReference("mobile", "Mobile app")
            )
        )

        assertEquals(anaId, resource.actor?.userId)
        assertEquals(anaId, resource.actor?.user?.userId)
        assertEquals("mobile", resource.actor?.client?.id)
        assertNull(resource.actor?.server)
    }

    @Test
    fun `toResource - Name the person who acted by their id where their account could not be read`() {
        val actor = mapper.toResource(
            withReferences(
                event(actor = AuditCause.PersonThroughClient(anaId, "mobile")),
                actorClient = ClientReference("mobile", "Mobile app")
            )
        ).actor

        assertEquals(anaId, actor?.userId)
        assertNull(actor?.user)
        assertEquals("mobile", actor?.client?.id)
    }

    @Test
    fun `toResource - Publish the server acting as server and nothing else`() {
        val actor = mapper.toResource(withReferences(event(actor = AuditCause.Server))).actor

        assertEquals(true, actor?.server)
        assertNull(actor?.userId)
        assertNull(actor?.user)
        assertNull(actor?.client)
    }
}
