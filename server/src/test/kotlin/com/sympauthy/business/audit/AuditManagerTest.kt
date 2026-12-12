package com.sympauthy.business.audit

import com.sympauthy.business.grant.Grant
import com.sympauthy.business.grant.GrantRevokedBy
import com.sympauthy.business.grant.ToldSession
import com.sympauthy.business.securitycontext.ObservedPlace
import com.sympauthy.business.securitycontext.UserSecurityContextManager
import com.sympauthy.business.sharedsignals.CredentialChangeType
import com.sympauthy.business.sharedsignals.CredentialType
import com.sympauthy.business.sharedsignals.SecurityEventManager
import com.sympauthy.config.audit.EnabledAuditConfig
import com.sympauthy.data.audit.AuditEventEntity
import com.sympauthy.data.audit.AuditEventRepository
import com.sympauthy.platform.queue.NewQueueItem
import com.sympauthy.platform.queue.QueueManager
import com.sympauthy.platform.telemetry.AuditRecordExporter
import io.micronaut.json.tree.JsonNode
import io.micronaut.serde.ObjectMapper
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.time.Duration
import java.util.*

@ExtendWith(MockKExtension::class)
class AuditManagerTest {

    private val auditEventRepository = mockk<AuditEventRepository>()

    private val auditEventMapper = mockk<AuditEventMapper>()

    /** Relaxed: who an event names is the resolver's, and tested there. */
    private val auditUserResolver = mockk<AuditUserResolver>(relaxed = true)

    private val userSecurityContextManager = mockk<UserSecurityContextManager>()

    private val queueManager = mockk<QueueManager>()

    private val auditRecordExporter = mockk<AuditRecordExporter>()

    private val retention = Duration.ofDays(400)

    private val securityEventManager = mockk<SecurityEventManager>(relaxed = true)

    private val manager = AuditManager(
        auditEventRepository = auditEventRepository,
        auditEventMapper = auditEventMapper,
        auditUserResolver = auditUserResolver,
        userSecurityContextManager = userSecurityContextManager,
        queuedAuditEventMapper = QueuedAuditEventMapper(ObjectMapper.getDefault()),
        queueManager = queueManager,
        auditRecordExporter = auditRecordExporter,
        uncheckedAuditConfig = EnabledAuditConfig(retention = retention),
        securityEventManager = securityEventManager
    )

    private val userId = UUID.randomUUID()

    private val adminId = UUID.randomUUID()

    private val document = ObjectMapper.getDefault().readValue("""{"class_uid":3002}""", JsonNode::class.java)!!

    /** The events written, in the order the mapper was handed them. */
    private val written = mutableListOf<AuditEvent>()

    /** Stub the write of every event, with telemetry exporting logs where [exportOn]. */
    private fun recording(exportOn: Boolean) {
        every { auditEventMapper.toOcsfDocument(capture(written)) } returns document
        every { auditEventMapper.toText(document) } returns """{"class_uid":3002}"""
        every { auditEventRepository.saveAll(any<List<AuditEventEntity>>()) } returns flowOf()
        every { auditRecordExporter.isExportOn } returns exportOn
    }

    /** A grant of the client `web`, exchanged from [actorGrantId] where it is an act-as grant. */
    private fun grantOfWeb(actorGrantId: UUID? = null): Grant = mockk {
        every { clientId } returns "web"
        every { this@mockk.actorGrantId } returns actorGrantId
    }

    @Test
    fun `causeOfRevocation - Name the administrator who revoked the grant`() {
        assertEquals(
            AuditCause.Administrator(adminId),
            manager.causeOfRevocation(mockk(), userId, GrantRevokedBy.ADMIN, adminId)
        )
    }

    @Test
    fun `causeOfRevocation - Name the person who revoked their own consent, and an administrator who revoked it`() {
        assertEquals(
            AuditCause.Person(userId),
            manager.causeOfRevocation(mockk(), userId, GrantRevokedBy.CONSENT_REVOKED, userId)
        )
        assertEquals(
            AuditCause.Administrator(adminId),
            manager.causeOfRevocation(mockk(), userId, GrantRevokedBy.CONSENT_REVOKED, adminId)
        )
    }

    @Test
    fun `causeOfRevocation - Name the server for a code replayed`() {
        assertEquals(
            AuditCause.Server,
            manager.causeOfRevocation(mockk(), userId, GrantRevokedBy.AUTHORIZATION_CODE_REPLAYED, null)
        )
    }

    @Test
    fun `causeOfRevocation - Name the person for a password reset`() {
        assertEquals(
            AuditCause.Person(userId),
            manager.causeOfRevocation(mockk(), userId, GrantRevokedBy.PASSWORD_RESET, null)
        )
    }

    @Test
    fun `causeOfRevocation - Name the person through the client for a revocation or a logout`() {
        listOf(GrantRevokedBy.CLIENT, GrantRevokedBy.LOGOUT).forEach { revokedBy ->
            assertEquals(
                AuditCause.PersonThroughClient(userId, "web"),
                manager.causeOfRevocation(grantOfWeb(), userId, revokedBy, null)
            )
        }
    }

    @Test
    fun `causeOfRevocation - Name the client alone for its act-as grant`() {
        val actAs = grantOfWeb(actorGrantId = UUID.randomUUID())

        listOf(GrantRevokedBy.CLIENT, GrantRevokedBy.LOGOUT).forEach { revokedBy ->
            assertEquals(AuditCause.Client("web"), manager.causeOfRevocation(actAs, userId, revokedBy, null))
        }
    }

    @Test
    fun `recordLogoffs - Record a Logoff for each grant a person is behind, and none for another`() = runTest {
        recording(exportOn = false)
        val personal = mockk<Grant> {
            every { id } returns UUID.randomUUID()
            every { this@mockk.userId } returns this@AuditManagerTest.userId
            every { clientId } returns "web"
            every { grantedScopes } returns listOf("openid")
        }
        val clientCredentials = mockk<Grant> { every { userId } returns null }

        manager.recordLogoffs(listOf(clientCredentials, personal), GrantRevokedBy.ADMIN, adminId)

        val logoff = written.single()
        assertEquals(AuditActivity.LOGOFF, logoff.activity)
        assertEquals(personal.id, logoff.sessionId)
        assertEquals(AuditAuthProtocol.OPENID, logoff.authProtocol)
        coVerify { auditUserResolver.resolveActor(AuditCause.Administrator(adminId), any()) }
    }

    @Test
    fun `recordLogoffs - Tell the stream of a client the sessions named, drawn from their Logoffs`() = runTest {
        recording(exportOn = false)
        val told = mockk<Grant> {
            every { id } returns UUID.randomUUID()
            every { this@mockk.userId } returns this@AuditManagerTest.userId
            every { clientId } returns "web"
            every { grantedScopes } returns listOf("openid")
        }
        val untold = mockk<Grant> {
            every { id } returns UUID.randomUUID()
            every { this@mockk.userId } returns this@AuditManagerTest.userId
            every { clientId } returns "web"
            every { grantedScopes } returns listOf("openid")
        }
        val toldSessions = mapOf(told.id to ToldSession(client = mockk(), maxAge = Duration.ofDays(1)))

        manager.recordLogoffs(listOf(told, untold), GrantRevokedBy.ADMIN, adminId, toldSessions = toldSessions)

        val logoff = written.single { it.sessionId == told.id }
        coVerify { securityEventManager.queueSessionRevoked(mapOf(told to logoff), toldSessions) }
    }

    @Test
    fun `recordPasswordReset - Tell it as a credential-change updating a password`() = runTest {
        recording(exportOn = false)

        manager.recordPasswordReset(userId)

        coVerify {
            securityEventManager.queueCredentialChange(
                written.single(), CredentialType.PASSWORD, CredentialChangeType.UPDATE
            )
        }
    }

    @Test
    fun `recordMfaFactorEnabled - Tell an enrolment and a removal as credential-changes of their credential type`() =
        runTest {
            recording(exportOn = false)

            manager.recordMfaFactorEnabled(userId, AuditAuthFactor.OTP, CredentialType.APP)
            manager.recordMfaFactorDisabled(
                userId, AuditCause.Administrator(adminId), AuditAuthFactor.WEBAUTHN, CredentialType.FIDO2_ROAMING
            )

            assertEquals(listOf(AuditAuthFactor.OTP, AuditAuthFactor.WEBAUTHN), written.map { it.authFactor })
            coVerifyOrder {
                securityEventManager.queueCredentialChange(written[0], CredentialType.APP, CredentialChangeType.CREATE)
                securityEventManager.queueCredentialChange(
                    written[1], CredentialType.FIDO2_ROAMING, CredentialChangeType.DELETE
                )
            }
        }

    @Test
    fun `recordLogoffs - Read the people of every grant, and the revoker, at once`() = runTest {
        recording(exportOn = false)
        val otherId = UUID.randomUUID()
        val grants = listOf(userId, otherId).map { personId ->
            mockk<Grant> {
                every { id } returns UUID.randomUUID()
                every { this@mockk.userId } returns personId
                every { clientId } returns "web"
                every { grantedScopes } returns emptyList()
            }
        }

        manager.recordLogoffs(grants, GrantRevokedBy.ADMIN, adminId)

        assertEquals(2, written.size)
        coVerify(exactly = 1) { auditUserResolver.resolveUsers(listOf(userId, otherId, adminId), any()) }
    }

    @Test
    fun `recordLogoffs - Name the revoker the caller gives over the one the grant records`() = runTest {
        recording(exportOn = false)
        val grant = mockk<Grant> {
            every { id } returns UUID.randomUUID()
            every { this@mockk.userId } returns this@AuditManagerTest.userId
            every { clientId } returns "web"
            every { grantedScopes } returns emptyList()
        }

        manager.recordLogoffs(listOf(grant), GrantRevokedBy.CONSENT_REVOKED, userId, AuditCause.Administrator(userId))

        coVerify { auditUserResolver.resolveActor(AuditCause.Administrator(userId), any()) }
    }

    @Test
    fun `recordLogon - Read the person once, as the account and as the actor`() = runTest {
        recording(exportOn = false)
        val sessionId = UUID.randomUUID()
        coEvery { userSecurityContextManager.findProvenPlaceOrNull(sessionId) } returns null
        val forUser = slot<ResolvedUsers>()
        val forActor = slot<ResolvedUsers>()

        manager.recordLogon(sessionId, userId, "web", null, AuditAuthProtocol.OAUTH2, isMfa = false)

        coVerify { auditUserResolver.resolveUser(userId, AuditUserType.USER, null, capture(forUser)) }
        coVerify { auditUserResolver.resolveActor(AuditCause.Person(userId), capture(forActor)) }
        assertSame(forUser.captured, forActor.captured)
    }

    @Test
    fun `recordLogoffs - Record nothing where no grant has a person behind it`() = runTest {
        val clientCredentials = mockk<Grant> { every { userId } returns null }

        manager.recordLogoffs(listOf(clientCredentials), GrantRevokedBy.CLIENT, null)

        verify(exactly = 0) { auditEventRepository.saveAll(any<List<AuditEventEntity>>()) }
    }

    @Test
    fun `recordLogon - Place the Logon where the session proved its credential`() = runTest {
        recording(exportOn = false)
        val sessionId = UUID.randomUUID()
        val proven = ObservedPlace(ipAddress = "203.0.113.7", userAgent = "Mozilla/5.0", geo = null)
        coEvery { userSecurityContextManager.findProvenPlaceOrNull(sessionId) } returns proven

        manager.recordLogon(sessionId, userId, "web", null, AuditAuthProtocol.OAUTH2, isMfa = true)

        val logon = written.single()
        assertSame(proven, logon.place)
        assertNull(logon.failure)
        assertEquals(true, logon.isMfa)
    }

    @Test
    fun `recordFailedLogon - Name no actor, and the account by the identifier as typed`() = runTest {
        recording(exportOn = false)

        manager.recordFailedLogon(
            userId, AuditFailure.INVALID_CREDENTIALS, "web", AuditAuthProtocol.OPENID, typedIdentifier = "Ada"
        )

        val logon = written.single()
        assertEquals(AuditFailure.INVALID_CREDENTIALS, logon.failure)
        assertNull(logon.actor)
        coVerify { auditUserResolver.resolveUser(userId, AuditUserType.USER, "Ada") }
    }

    @Test
    fun `recordPasswordReset - Queue the event for the collector for as long as it is kept, while logs export`() =
        runTest {
            recording(exportOn = true)
            val queued = slot<List<NewQueueItem>>()
            coEvery { queueManager.enqueueAll(capture(queued)) } returns Unit

            manager.recordPasswordReset(userId)

            val item = queued.captured.single()
            assertEquals(AuditDeliverer.DESTINATION, item.destination)
            assertEquals(AuditDeliverer.KIND, item.kind)
            assertEquals(retention, item.maxAge)
            assertEquals("ocsf.user_management.password_reset", queuedEventOf(item).eventName)
        }

    @Test
    fun `recordPasswordReset - Queue nothing while telemetry exports no logs, writing the event all the same`() =
        runTest {
            recording(exportOn = false)

            manager.recordPasswordReset(userId)

            verify { auditEventRepository.saveAll(any<List<AuditEventEntity>>()) }
            coVerify(exactly = 0) { queueManager.enqueueAll(any()) }
        }

    @Test
    fun `recordFailedPasswordReset - Queue a failure as failed`() = runTest {
        recording(exportOn = true)
        val queued = slot<List<NewQueueItem>>()
        coEvery { queueManager.enqueueAll(capture(queued)) } returns Unit

        manager.recordFailedPasswordReset(userId, AuditFailure.INVALID_CREDENTIALS)

        assertEquals(true, queuedEventOf(queued.captured.single()).failed)
    }

    @Test
    fun `recordPrivilegesAssigned - Record nothing where no scope was added`() = runTest {
        manager.recordPrivilegesAssigned(userId, emptyList())

        verify(exactly = 0) { auditEventRepository.saveAll(any<List<AuditEventEntity>>()) }
    }

    @Test
    fun `recordUserUpdated - Record nothing where nothing changed`() = runTest {
        manager.recordUserUpdated(userId, AuditUserChanges(), AuditCause.Person(userId))

        verify(exactly = 0) { auditEventRepository.saveAll(any<List<AuditEventEntity>>()) }
    }

    @Test
    fun `recordUserUpdated - Record what changed, made by the cause`() = runTest {
        recording(exportOn = false)
        val changes = AuditUserChanges(providerUnlinked = "discord")

        manager.recordUserUpdated(userId, changes, AuditCause.Administrator(adminId))

        val update = written.single()
        assertEquals(AuditActivity.UPDATE_USER, update.activity)
        assertEquals(changes, update.changes)
        coVerify { auditUserResolver.resolveActor(AuditCause.Administrator(adminId), any()) }
    }

    @Test
    fun `recordInvitationCreated - Record the invitation, naming no account`() = runTest {
        recording(exportOn = false)
        val invitationId = UUID.randomUUID()

        manager.recordInvitationCreated(invitationId, AuditCause.Server)

        val created = written.single()
        assertEquals(AuditActivity.CREATE_ENTITY, created.activity)
        assertEquals(invitationId, created.invitationId)
        assertNull(created.user)
    }

    private fun queuedEventOf(item: NewQueueItem): QueuedAuditEvent =
        QueuedAuditEventMapper(ObjectMapper.getDefault()).toQueuedAuditEvent(item.payload)
}
