package com.sympauthy.api.operator.admin

import com.sympauthy.api.exception.LocalizedHttpException
import com.sympauthy.api.operator.admin.mapper.AdminCollectionCapabilitiesResourceMapper
import com.sympauthy.api.operator.admin.mapper.AdminInvitationResourceMapper
import com.sympauthy.api.operator.admin.resource.AdminCreateInvitationInputResource
import com.sympauthy.api.operator.admin.resource.AdminCreatedInvitationResource
import com.sympauthy.api.operator.admin.resource.AdminInvitationActorResource
import com.sympauthy.api.operator.admin.resource.AdminInvitationDetailResource
import com.sympauthy.api.operator.admin.resource.AdminInvitationSummaryResource
import com.sympauthy.api.util.DEFAULT_PAGE
import com.sympauthy.api.util.TEST_DEFAULT_PAGE_SIZE
import com.sympauthy.api.util.collectionRequest
import com.sympauthy.api.util.defaultPaginationUtil
import com.sympauthy.business.audience.manager.AudienceManager
import com.sympauthy.business.audience.model.Audience
import com.sympauthy.business.collection.manager.InvitationCollectionManager
import com.sympauthy.business.collection.manager.InvitationCollectionManager.InvitationDetail
import com.sympauthy.business.collection.manager.InvitationCollectionManager.InvitationSummary
import com.sympauthy.business.collection.model.CollectionCapabilities
import com.sympauthy.business.collection.model.CollectionCriteria
import com.sympauthy.business.collection.model.CollectionField
import com.sympauthy.business.collection.model.CollectionFieldType
import com.sympauthy.business.collection.model.CollectionOperator
import com.sympauthy.business.collection.model.Page
import com.sympauthy.business.collection.model.PageParams
import com.sympauthy.business.collection.model.enumFieldValues
import com.sympauthy.business.invitation.manager.InvitationManager
import com.sympauthy.business.invitation.model.Invitation
import com.sympauthy.business.invitation.model.InvitationCreatedBy
import com.sympauthy.business.invitation.model.InvitationRevokedBy
import com.sympauthy.business.invitation.model.InvitationStatus
import com.sympauthy.business.token.model.AuthenticationToken
import com.sympauthy.security.UserAuthentication
import io.micronaut.http.HttpStatus
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class AdminInvitationControllerTest {

    @MockK
    lateinit var audienceManager: AudienceManager

    @MockK
    lateinit var invitationManager: InvitationManager

    @MockK
    lateinit var invitationCollectionManager: InvitationCollectionManager

    @MockK
    lateinit var invitationMapper: AdminInvitationResourceMapper

    @MockK
    lateinit var capabilitiesMapper: AdminCollectionCapabilitiesResourceMapper

    @Suppress("unused")
    private val paginationUtil = defaultPaginationUtil()

    @InjectMockKs
    lateinit var controller: AdminInvitationController

    private val createdAt: LocalDateTime = LocalDateTime.of(2025, 1, 1, 0, 0)

    private val defaultPage = PageParams(DEFAULT_PAGE, TEST_DEFAULT_PAGE_SIZE)

    private val statusField = CollectionField(
        name = "status",
        type = CollectionFieldType.ENUM,
        key = "fields.invitation_status",
        operators = setOf(CollectionOperator.EQ),
        values = enumFieldValues<InvitationStatus>("fields.invitation_status")
    )

    private val capabilities = CollectionCapabilities(listOf(statusField), emptyList())

    private val adminId: UUID = UUID.fromString("00000000-0000-0000-0000-0000000000a1")

    private fun authentication(): UserAuthentication = mockk {
        every { authenticationToken } returns mockk<AuthenticationToken> {
            every { grant } returns mockk { every { userId } returns adminId }
        }
    }

    private fun pageOf(vararg invitations: Invitation) = Page(
        items = invitations.map { InvitationSummary(it, null) },
        page = DEFAULT_PAGE,
        size = TEST_DEFAULT_PAGE_SIZE,
        total = invitations.size
    )

    private fun id(last: Int): UUID = UUID.fromString("00000000-0000-0000-0000-00000000000$last")

    private fun invitation(id: UUID, createdAt: LocalDateTime) = Invitation(
        id = id,
        audienceId = "default",
        tokenPrefix = "abcdefgh",
        claims = null,
        lockedClaims = emptyList(),
        note = null,
        status = InvitationStatus.PENDING,
        createdBy = InvitationCreatedBy.ADMIN,
        createdById = adminId.toString(),
        consumedByUserId = null,
        createdAt = createdAt,
        expiresAt = createdAt.plusDays(7),
        consumedAt = null,
        revokedAt = null,
        revokedBy = null,
        revokedById = null
    )

    private fun detail(invitation: Invitation) = InvitationDetail(
        invitation = invitation,
        createdByUser = null,
        createdByClient = null,
        revokedByUser = null,
        revokedByClient = null,
        user = null
    )

    private val createdByResource = AdminInvitationActorResource(
        kind = "admin",
        id = adminId.toString(),
        displayName = null,
        user = null
    )

    private fun mockResource(invitationId: UUID) = AdminInvitationSummaryResource(
        invitationId = invitationId,
        audienceId = "default",
        tokenPrefix = "abcdefgh",
        status = "pending",
        claims = null,
        lockedClaims = null,
        note = null,
        createdBy = createdByResource,
        createdAt = createdAt,
        expiresAt = createdAt.plusDays(7),
        userId = null,
        consumedAt = null,
        revokedAt = null
    )

    private fun mockDetailResource(invitationId: UUID) = AdminInvitationDetailResource(
        invitationId = invitationId,
        audienceId = "default",
        tokenPrefix = "abcdefgh",
        status = "pending",
        claims = null,
        lockedClaims = null,
        note = null,
        createdBy = createdByResource,
        createdAt = createdAt,
        expiresAt = createdAt.plusDays(7),
        user = null,
        consumedAt = null,
        revokedAt = null,
        revokedBy = null
    )

    @Test
    fun `createInvitation - Create the invitation the body names, as the administrator calling`() = runTest {
        val audience = Audience(id = "default", tokenAudience = "https://default.example.com")
        val invitation = invitation(id(1), createdAt)
        val resource = AdminCreatedInvitationResource(
            invitationId = invitation.id,
            token = "raw-token",
            audienceId = "default",
            status = "pending",
            claims = null,
            lockedClaims = null,
            note = "welcome",
            createdAt = createdAt,
            expiresAt = LocalDateTime.of(2026, 12, 1, 0, 0)
        )
        val claims = mapOf("custom_region" to "eu-west")

        every { audienceManager.findAudienceByIdOrNull("default") } returns audience
        coEvery {
            invitationManager.createInvitation(
                audience = audience,
                claims = claims,
                lockedClaims = null,
                note = "welcome",
                expiresAt = LocalDateTime.of(2026, 12, 1, 0, 0),
                createdBy = InvitationCreatedBy.ADMIN,
                createdById = adminId.toString(),
                doors = null
            )
        } returns (invitation to "raw-token")
        every { invitationMapper.toCreatedResource(invitation, "raw-token") } returns resource

        val result = controller.createInvitation(
            AdminCreateInvitationInputResource(
                audienceId = "default",
                expiresAt = "2026-12-01T00:00:00",
                claims = claims,
                lockedClaims = null,
                note = "welcome"
            ),
            authentication()
        )

        assertSame(resource, result)
    }

    @Test
    fun `createInvitation - Refuse an expires_at carrying a zone before asking the manager`() = runTest {
        val exception = assertThrows<LocalizedHttpException> {
            controller.createInvitation(
                AdminCreateInvitationInputResource(
                    audienceId = "default",
                    expiresAt = "2026-12-01T00:00:00Z",
                    claims = null,
                    lockedClaims = null,
                    note = null
                ),
                mockk<UserAuthentication>()
            )
        }

        assertEquals("invitation.expires_at.malformed", exception.detailsId)
    }

    @Test
    fun `createInvitation - Refuse an audience the configuration does not declare before asking the manager`() =
        runTest {
            every { audienceManager.findAudienceByIdOrNull("no-such-audience") } returns null

            val exception = assertThrows<LocalizedHttpException> {
                controller.createInvitation(
                    AdminCreateInvitationInputResource(
                        audienceId = "no-such-audience",
                        expiresAt = null,
                        claims = null,
                        lockedClaims = null,
                        note = null
                    ),
                    mockk<UserAuthentication>()
                )
            }

            assertEquals(HttpStatus.BAD_REQUEST, exception.status)
            assertEquals("invitation.unknown_audience", exception.detailsId)
            assertEquals("no-such-audience", exception.values["audience"])
        }

    @Test
    fun `listInvitations - Map every invitation the page holds, in the order it holds them`() = runTest {
        val first = invitation(id(1), createdAt)
        val second = invitation(id(2), createdAt)

        coEvery { invitationCollectionManager.capabilities() } returns capabilities
        coEvery { invitationCollectionManager.listInvitations(any(), defaultPage) } returns pageOf(first, second)
        listOf(first, second).forEach {
            every { invitationMapper.toSummaryResource(InvitationSummary(it, null)) } returns mockResource(it.id)
        }

        val result = controller.listInvitations(collectionRequest(), null, null, null, null)

        assertEquals(listOf(first.id, second.id), result.invitations.map { it.invitationId })
    }

    @Test
    fun `listInvitations - Hand the manager the criteria the request carries, on the page it names`() =
        runTest {
            val revoked = invitation(id(1), createdAt)
            val resource = mockResource(revoked.id)
            val criteria = slot<CollectionCriteria>()

            coEvery { invitationCollectionManager.capabilities() } returns capabilities
            coEvery {
                invitationCollectionManager.listInvitations(capture(criteria), PageParams(1, 2))
            } returns pageOf(revoked)
            every { invitationMapper.toSummaryResource(InvitationSummary(revoked, null)) } returns resource

            val result = controller.listInvitations(collectionRequest("status=revoked"), 1, 2, null, null)

            assertSame(resource, result.invitations.single())
            assertEquals(listOf("revoked"), criteria.captured.filters.single().values)
        }

    @Test
    fun `listInvitations - Refuse a status the set does not hold`() = runTest {
        coEvery { invitationCollectionManager.capabilities() } returns capabilities

        // The manager is left unstubbed on purpose: reaching the assertion is proof it was never asked.
        val exception = assertThrows<LocalizedHttpException> {
            controller.listInvitations(collectionRequest("status=cancelled"), null, null, null, null)
        }

        assertEquals(HttpStatus.BAD_REQUEST, exception.status)
        assertEquals("collection.filter.value.unsupported", exception.detailsId)
    }

    @Test
    fun `listInvitations - Publish the page the manager answered, not the one that was asked for`() = runTest {
        coEvery { invitationCollectionManager.capabilities() } returns capabilities
        coEvery { invitationCollectionManager.listInvitations(any(), defaultPage) } returns
                Page(items = emptyList(), page = 3, size = 7, total = 42)

        val result = controller.listInvitations(collectionRequest(), null, null, null, null)

        assertEquals(3, result.page)
        assertEquals(7, result.size)
        assertEquals(42, result.total)
    }

    @Test
    fun `getInvitation - Answer the invitation the identifier names, with everyone it names`() = runTest {
        val detail = detail(invitation(id(1), createdAt))
        val resource = mockDetailResource(id(1))

        coEvery { invitationCollectionManager.findInvitationOrNull(id(1)) } returns detail
        every { invitationMapper.toDetailResource(detail) } returns resource

        assertSame(resource, controller.getInvitation(id(1)))
    }

    @Test
    fun `getInvitation - Answer not_found for an identifier no invitation has`() = runTest {
        coEvery { invitationCollectionManager.findInvitationOrNull(id(1)) } returns null

        val exception = assertThrows<LocalizedHttpException> {
            controller.getInvitation(id(1))
        }

        assertEquals(HttpStatus.NOT_FOUND, exception.status)
        assertEquals("not_found", exception.detailsId)
    }

    @Test
    fun `revokeInvitation - Revoke the invitation the identifier names, as the administrator calling`() = runTest {
        val pending = invitation(id(1), createdAt)
        val revoked = pending.copy(
            status = InvitationStatus.REVOKED,
            revokedBy = InvitationRevokedBy.ADMIN,
            revokedById = adminId.toString()
        )
        val detail = detail(revoked)
        val resource = mockDetailResource(revoked.id)

        coEvery { invitationManager.findByIdOrNull(pending.id) } returns pending
        coEvery {
            invitationManager.revokeInvitation(pending, InvitationRevokedBy.ADMIN, adminId.toString())
        } returns revoked
        coEvery { invitationCollectionManager.fetchDetail(revoked) } returns detail
        every { invitationMapper.toDetailResource(detail) } returns resource

        assertSame(resource, controller.revokeInvitation(pending.id, authentication()))
    }

    @Test
    fun `revokeInvitation - Answer not_found for an identifier no invitation has`() = runTest {
        coEvery { invitationManager.findByIdOrNull(id(1)) } returns null

        // The revoke is left unstubbed on purpose: reaching the assertion is proof it was never asked.
        val exception = assertThrows<LocalizedHttpException> {
            controller.revokeInvitation(id(1), mockk<UserAuthentication>())
        }

        assertEquals(HttpStatus.NOT_FOUND, exception.status)
        assertEquals("not_found", exception.detailsId)
    }
}
