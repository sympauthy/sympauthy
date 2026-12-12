package com.sympauthy.business.collection

import com.sympauthy.api.criteriaOf
import com.sympauthy.business.audit.AuditActivity
import com.sympauthy.business.audit.AuditCause
import com.sympauthy.business.audit.AuditSubject
import com.sympauthy.business.audit.RecordedAuditEvent
import com.sympauthy.business.audit.RecordedAuditEventMapper
import com.sympauthy.business.claim.ClaimManager
import com.sympauthy.business.claim.ClaimValueMapper
import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.claim.EnabledClaim
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.client.ClientReference
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserStatus
import com.sympauthy.business.user.UserWithIdentifierClaims
import com.sympauthy.config.audit.AuditConfig
import com.sympauthy.config.audit.EnabledAuditConfig
import com.sympauthy.data.audit.AuditEventComparison
import com.sympauthy.data.audit.AuditEventCondition
import com.sympauthy.data.audit.AuditEventCriteria
import com.sympauthy.data.audit.AuditEventEntity
import com.sympauthy.data.audit.AuditEventRepository
import com.sympauthy.data.audit.AuditEventSearch
import com.sympauthy.data.audit.findPage
import io.micronaut.data.model.Pageable
import io.micronaut.data.repository.jpa.criteria.QuerySpecification
import io.micronaut.serde.ObjectMapper
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.time.Duration
import java.time.LocalDateTime
import java.util.*
import io.micronaut.data.model.Page as DataPage

@ExtendWith(MockKExtension::class)
class AuditEventCollectionManagerTest {

    @MockK
    lateinit var auditEventRepository: AuditEventRepository

    @MockK
    lateinit var recordedAuditEventMapper: RecordedAuditEventMapper

    @MockK
    lateinit var collectedClaimManager: CollectedClaimManager

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var clientManager: ClientManager

    private val retention = Duration.ofDays(90)

    private lateinit var manager: AuditEventCollectionManager

    private val email by lazy { mockk<EnabledClaim> { every { id } returns "email" } }

    /** An identifier claim named as one of the collection's own fields, which the field wins over. */
    private val address by lazy { mockk<EnabledClaim> { every { id } returns "address" } }

    private val firstPage = PageParams(page = 0, size = 20)

    private val anaId = UUID.randomUUID()

    private val adminId = UUID.randomUUID()

    private val time = LocalDateTime.of(2026, 11, 10, 7, 41, 3)

    private val clientFieldValues = listOf("web", "legacy").map { CollectionFieldValue(it, "fields.client_id.$it") }

    /** What the last page read handed the repository. */
    private val asked = slot<AuditEventCriteria>()

    private val newestFirst = slot<Boolean>()

    @BeforeEach
    fun setUp() {
        manager = AuditEventCollectionManager(
            auditEventRepository = auditEventRepository,
            recordedAuditEventMapper = recordedAuditEventMapper,
            collectedClaimManager = collectedClaimManager,
            claimManager = claimManager,
            clientManager = clientManager,
            claimValueMapper = ClaimValueMapper(ObjectMapper.getDefault()),
            uncheckedAuditConfig = EnabledAuditConfig(retention = retention) as AuditConfig
        )
    }

    private fun knownConfiguration() {
        every { claimManager.listIdentifierClaims() } returns listOf(email, address)
        coEvery { auditEventRepository.findDistinctClientIds() } returns listOf("legacy")
        coEvery { clientManager.getClientFieldValues(listOf("legacy")) } returns clientFieldValues
    }

    /** Stub the page the repository reads as holding [events], out of [total]. */
    private fun knownPage(vararg events: RecordedAuditEvent, total: Long = events.size.toLong()) {
        mockkStatic("com.sympauthy.data.audit.AuditEventRepositoryKt")
        val entities = events.map { event ->
            mockk<AuditEventEntity>().also { every { recordedAuditEventMapper.toRecordedAuditEvent(it) } returns event }
        }
        coEvery {
            auditEventRepository.findPage(capture(asked), capture(newestFirst), any(), any())
        } returns DataPage.of(entities, Pageable.from(0, 20), total)
        coEvery { collectedClaimManager.listUsersWithIdentifierClaims(any()) } answers {
            firstArg<List<UUID>>().associateWith { UserWithIdentifierClaims(user(it), emptyList()) }
        }
        coEvery { clientManager.getClientReferences(any()) } answers {
            firstArg<Collection<String>>().associateWith { ClientReference(it, null) }
        }
    }

    private fun user(id: UUID) = User(
        id = id,
        status = UserStatus.ENABLED,
        creationDate = time,
        sessionId = null
    )

    private fun event(
        about: AuditSubject = AuditSubject.User(anaId),
        actor: AuditCause? = null,
        clientId: String? = null
    ) = RecordedAuditEvent(
        id = UUID.randomUUID(),
        time = time,
        activity = AuditActivity.LOGON,
        failure = null,
        about = about,
        actor = actor,
        clientId = clientId,
        address = null
    )

    @Test
    fun `capabilities - Publish the fields, the default order and the time with its retention`() = runTest {
        val capabilities = capabilities()

        assertEquals(
            listOf("time", "type", "status", "user", "client"),
            capabilities.filterFields.map(CollectionField::name)
        )
        assertEquals(listOf("client", "address", "id", "email"), capabilities.searchFields.map(CollectionField::name))
        assertEquals(listOf("time"), capabilities.sortFields.map(CollectionField::name))
        assertEquals(listOf("time"), capabilities.defaultSort.map(CollectionSortKey::spelling))
        assertEquals("time", capabilities.time?.field?.name)
        assertEquals(retention, capabilities.time?.retention)
        assertEquals(
            AuditActivity.entries.size,
            capabilities.fieldOrNull("type")?.values?.size
        )
        assertEquals(listOf("success", "failure"), capabilities.fieldOrNull("status")?.values?.map { it.value })
        assertEquals(clientFieldValues, capabilities.fieldOrNull("client")?.values)
    }

    @Test
    fun `listEvents - Read oldest first where no order is asked for, and newest first where asked`() = runTest {
        knownPage()

        manager.listEvents(criteriaOf(), firstPage)
        assertFalse(newestFirst.captured)

        manager.listEvents(criteriaOf(sort = "-time"), firstPage)
        assertTrue(newestFirst.captured)
    }

    @Test
    fun `listEvents - Ask for the activities and the outcome the criteria leave`() = runTest {
        knownPage()

        manager.listEvents(
            criteriaOf(
                "type.in" to "authentication.logon,authentication.logoff",
                "type.ne" to "authentication.logoff",
                "status" to "failure"
            ),
            firstPage
        )

        assertEquals(setOf(AuditActivity.LOGON.name), asked.captured.activities)
        assertEquals(true, asked.captured.failed)
    }

    @Test
    fun `listEvents - Ask nothing of the outcome where both are left`() = runTest {
        knownPage()

        manager.listEvents(criteriaOf("status.in" to "success,failure"), firstPage)

        assertNull(asked.captured.failed)
        assertNull(asked.captured.activities)
    }

    @Test
    fun `listEvents - Answer an empty page without reading where the criteria leave no value`() = runTest {
        knownConfiguration()

        val page = manager.listEvents(criteriaOf("status" to "success", "status.ne" to "success"), firstPage)

        assertEquals(0, page.total)
        assertTrue(page.items.isEmpty())
        coVerify(exactly = 0) {
            auditEventRepository.findAll(any<QuerySpecification<AuditEventEntity>>(), any<Pageable>())
        }
    }

    @Test
    fun `listEvents - Ask for the moment, the account and the client as each criterion names them`() = runTest {
        knownPage()
        val from = time.minusDays(1)

        manager.listEvents(
            criteriaOf(
                "time.gte" to from.toString(),
                "time.lte" to time.toString(),
                "user" to anaId.toString(),
                "client.ne" to "web"
            ),
            firstPage
        )

        assertEquals(
            listOf(
                AuditEventCondition.Compared(AuditEventComparison.GTE, from),
                AuditEventCondition.Compared(AuditEventComparison.LTE, time)
            ),
            asked.captured.creationDates
        )
        assertEquals(listOf(AuditEventCondition.OneOf(listOf(anaId))), asked.captured.aboutUserIds)
        assertEquals(listOf(AuditEventCondition.NoneOf("web")), asked.captured.clientIds)
    }

    @Test
    fun `listEvents - Search the identifier claims published as searched, as their values are stored`() = runTest {
        knownPage()

        manager.listEvents(criteriaOf(query = "ana\"@"), firstPage)

        assertEquals(AuditEventSearch("ana\"@", listOf("email"), "ana\\\"@"), asked.captured.search)
    }

    @Test
    fun `listEvents - Name the accounts and the clients each event names, and count the whole`() = runTest {
        val logoff = event(actor = AuditCause.Administrator(adminId), clientId = "web")
        val failedClient = event(about = AuditSubject.Client("legacy"))
        val throughClient = event(actor = AuditCause.PersonThroughClient(anaId, "mobile"))
        knownPage(logoff, failedClient, throughClient, total = 1_284)

        val page = manager.listEvents(criteriaOf(), firstPage)

        assertEquals(1_284, page.total)
        val (first, second, third) = page.items
        assertSame(logoff, first.event)
        assertEquals(anaId, first.aboutUser?.user?.id)
        assertEquals(adminId, first.actorUser?.user?.id)
        assertNull(first.actorClient)
        assertEquals("web", first.client?.id)
        assertEquals("legacy", second.aboutClient?.id)
        assertNull(second.aboutUser)
        assertEquals("mobile", third.actorClient?.id)
        assertEquals(anaId, third.actorUser?.user?.id)
    }

    private suspend fun capabilities(): CollectionCapabilities {
        knownConfiguration()
        return manager.capabilities()
    }

    private suspend fun criteriaOf(
        vararg filters: Pair<String, String>,
        sort: String? = null,
        query: String? = null
    ): CollectionCriteria = capabilities().criteriaOf(*filters, sort = sort, query = query)
}
