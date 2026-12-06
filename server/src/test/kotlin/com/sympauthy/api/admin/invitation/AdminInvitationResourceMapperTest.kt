package com.sympauthy.api.admin.invitation

import com.sympauthy.api.admin.user.AdminUserResourceMapper
import com.sympauthy.business.claim.model.CollectedClaim
import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.client.model.ClientReference
import com.sympauthy.business.collection.manager.InvitationCollectionManager.InvitationDetail
import com.sympauthy.business.collection.manager.InvitationCollectionManager.InvitationSummary
import com.sympauthy.business.invitation.model.Invitation
import com.sympauthy.business.invitation.model.InvitationActor
import com.sympauthy.business.invitation.model.InvitationStatus
import com.sympauthy.business.user.model.User
import com.sympauthy.business.user.model.UserStatus
import com.sympauthy.business.user.model.UserWithIdentifierClaims
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.util.*

class AdminInvitationResourceMapperTest {

    private val mapper = AdminInvitationResourceMapper(AdminUserResourceMapper())

    private val createdAt: LocalDateTime = LocalDateTime.of(2026, 1, 1, 0, 0)

    private val adminId: UUID = UUID.randomUUID()

    private val billing = ClientReference(id = "billing-web", displayName = "Billing portal")

    private fun invitation(
        status: InvitationStatus = InvitationStatus.PENDING,
        createdBy: InvitationActor = InvitationActor.Admin(adminId),
        consumedByUserId: UUID? = null,
        revokedBy: InvitationActor? = null
    ) = Invitation(
        id = UUID.randomUUID(),
        audienceId = "default",
        tokenPrefix = "abcdefgh",
        claims = null,
        lockedClaims = emptyList(),
        note = null,
        status = status,
        createdBy = createdBy,
        consumedByUserId = consumedByUserId,
        createdAt = createdAt,
        expiresAt = createdAt.plusDays(7),
        consumedAt = consumedByUserId?.let { createdAt.plusHours(1) },
        revokedAt = revokedBy?.let { createdAt.plusHours(1) },
        revokedBy = revokedBy
    )

    private fun user(id: UUID, email: String) = UserWithIdentifierClaims(
        user = User(
            id = id,
            status = UserStatus.ENABLED,
            creationDate = createdAt,
            sessionId = null,
            lastAuthenticationDate = createdAt,
            lastRefreshDate = createdAt
        ),
        identifierClaims = listOf(
            CollectedClaim(
                userId = id,
                claim = mockk<EnabledClaim> { every { this@mockk.id } returns "email" },
                value = email,
                verified = true,
                collectionDate = createdAt,
                verificationDate = createdAt
            )
        )
    )

    private fun detail(
        invitation: Invitation,
        createdByUser: UserWithIdentifierClaims? = null,
        createdByClient: ClientReference? = null,
        revokedByUser: UserWithIdentifierClaims? = null,
        revokedByClient: ClientReference? = null,
        user: UserWithIdentifierClaims? = null
    ) = InvitationDetail(invitation, createdByUser, createdByClient, revokedByUser, revokedByClient, user)

    @Test
    fun `toSummaryResource - Name a client creator by its display name, and an administrator by identifier alone`() {
        val byClient = mapper.toSummaryResource(
            InvitationSummary(invitation(createdBy = InvitationActor.Client("billing-web")), billing)
        )
        val byAdmin = mapper.toSummaryResource(InvitationSummary(invitation(), createdByClient = null))

        assertEquals("client", byClient.createdBy.kind)
        assertEquals("billing-web", byClient.createdBy.id)
        assertEquals("Billing portal", byClient.createdBy.displayName)
        assertEquals("admin", byAdmin.createdBy.kind)
        assertEquals(adminId.toString(), byAdmin.createdBy.id)
        assertNull(byAdmin.createdBy.user)
    }

    @Test
    fun `toSummaryResource - Keep the identifier of the user who consumed the invitation`() {
        val consumerId = UUID.randomUUID()

        val resource = mapper.toSummaryResource(
            InvitationSummary(invitation(InvitationStatus.CONSUMED, consumedByUserId = consumerId), null)
        )

        assertEquals("consumed", resource.status)
        assertEquals(consumerId, resource.userId)
    }

    @Test
    fun `toDetailResource - Name the administrator who created it by their identifier claims, and nothing else`() {
        val resource = mapper.toDetailResource(
            detail(invitation(), createdByUser = user(adminId, "ada@example.com"))
        )

        assertEquals(adminId, resource.createdBy.user?.userId)
        assertEquals(mapOf("email" to "ada@example.com"), resource.createdBy.user?.claims)
        assertNull(resource.createdBy.user?.lastAuthenticatedAt)
        assertNull(resource.createdBy.displayName)
    }

    @Test
    fun `toDetailResource - Keep naming an administrator whose account is no longer there by their identifier`() {
        val resource = mapper.toDetailResource(detail(invitation(), createdByUser = null))

        assertEquals("admin", resource.createdBy.kind)
        assertEquals(adminId.toString(), resource.createdBy.id)
        assertNull(resource.createdBy.user)
    }

    @Test
    fun `toDetailResource - Name nobody as the revoker of an invitation still pending`() {
        assertNull(mapper.toDetailResource(detail(invitation())).revokedBy)
    }

    @Test
    fun `toDetailResource - Name the client and the bootstrap invitation that revoked it`() {
        val byClient = mapper.toDetailResource(
            detail(
                invitation(InvitationStatus.REVOKED, revokedBy = InvitationActor.Client("billing-web")),
                revokedByClient = billing
            )
        )
        val byBootstrap = mapper.toDetailResource(
            detail(invitation(InvitationStatus.REVOKED, revokedBy = InvitationActor.Bootstrap("first-admin")))
        )

        assertEquals("client", byClient.revokedBy?.kind)
        assertEquals("Billing portal", byClient.revokedBy?.displayName)
        assertEquals("bootstrap", byBootstrap.revokedBy?.kind)
        assertEquals("first-admin", byBootstrap.revokedBy?.id)
        assertNull(byBootstrap.revokedBy?.displayName)
    }

    @Test
    fun `toDetailResource - Name the person who signed up with the invitation`() {
        val consumerId = UUID.randomUUID()

        val resource = mapper.toDetailResource(
            detail(
                invitation(InvitationStatus.CONSUMED, consumedByUserId = consumerId),
                user = user(consumerId, "jane@example.com")
            )
        )

        assertEquals(consumerId, resource.user?.userId)
        assertEquals(mapOf("email" to "jane@example.com"), resource.user?.claims)
    }
}
