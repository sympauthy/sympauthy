package com.sympauthy.api.admin.audit

import com.sympauthy.api.DEFAULT_PAGE
import com.sympauthy.api.TEST_DEFAULT_PAGE_SIZE
import com.sympauthy.api.admin.AdminCollectionCapabilitiesResourceMapper
import com.sympauthy.api.collectionRequest
import com.sympauthy.api.defaultPaginationUtil
import com.sympauthy.api.exception.LocalizedHttpException
import com.sympauthy.business.collection.AuditEventCollectionManager
import com.sympauthy.business.collection.AuditEventCollectionManager.AuditEventWithReferences
import com.sympauthy.business.collection.CollectionCapabilities
import com.sympauthy.business.collection.CollectionCriteria
import com.sympauthy.business.collection.CollectionField
import com.sympauthy.business.collection.CollectionFieldType
import com.sympauthy.business.collection.CollectionOperator
import com.sympauthy.business.collection.Page
import com.sympauthy.business.collection.PageParams
import io.micronaut.http.HttpStatus
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(MockKExtension::class)
class AdminAuditEventControllerTest {

    @MockK
    lateinit var auditEventCollectionManager: AuditEventCollectionManager

    @MockK
    lateinit var auditEventMapper: AdminAuditEventResourceMapper

    @MockK
    lateinit var capabilitiesMapper: AdminCollectionCapabilitiesResourceMapper

    @Suppress("unused")
    private val paginationUtil = defaultPaginationUtil()

    @InjectMockKs
    lateinit var controller: AdminAuditEventController

    private val defaultPage = PageParams(DEFAULT_PAGE, TEST_DEFAULT_PAGE_SIZE)

    private val time = CollectionField(
        name = "time",
        type = CollectionFieldType.DATE_TIME,
        key = "fields.audit_event_time",
        operators = CollectionFieldType.DATE_TIME.operators,
        sortable = true
    )

    private val capabilities = CollectionCapabilities(fields = listOf(time), defaultSort = emptyList())

    @Test
    fun `listAuditEvents - Hand the manager the criteria the request carries, on the page it names`() = runTest {
        val event = mockk<AuditEventWithReferences>()
        val resource = mockk<AdminAuditEventResource>()
        val criteria = slot<CollectionCriteria>()
        coEvery { auditEventCollectionManager.capabilities() } returns capabilities
        coEvery { auditEventCollectionManager.listEvents(capture(criteria), PageParams(1, 2)) } returns
            Page(items = listOf(event), page = 1, size = 2, total = 3)
        every { auditEventMapper.toResource(event) } returns resource

        val result = controller.listAuditEvents(
            collectionRequest("time.gte=2026-11-10T00:00:00"), 1, 2, "-time", null
        )

        assertSame(resource, result.events.single())
        assertEquals(CollectionOperator.GTE, criteria.captured.filters.single().operator)
        assertEquals(true, criteria.captured.sort.single().descending)
        assertEquals(3, result.total)
    }

    @Test
    fun `listAuditEvents - Refuse a criterion on a field the collection does not filter on`() = runTest {
        coEvery { auditEventCollectionManager.capabilities() } returns capabilities

        // The manager is left unstubbed on purpose: reaching the assertion is proof it was never asked.
        val exception = assertThrows<LocalizedHttpException> {
            controller.listAuditEvents(collectionRequest("address=203.0.113.42"), null, null, null, null)
        }

        assertEquals(HttpStatus.BAD_REQUEST, exception.status)
        assertEquals("collection.filter.unknown_field", exception.detailsId)
    }

    @Test
    fun `listAuditEvents - Publish the page the manager answered, not the one that was asked for`() = runTest {
        coEvery { auditEventCollectionManager.capabilities() } returns capabilities
        coEvery { auditEventCollectionManager.listEvents(any(), defaultPage) } returns
            Page(items = emptyList(), page = 3, size = 7, total = 42)

        val result = controller.listAuditEvents(collectionRequest(), null, null, null, null)

        assertEquals(3, result.page)
        assertEquals(7, result.size)
        assertEquals(42, result.total)
    }
}
