package com.sympauthy.business.collection.manager

import com.sympauthy.api.util.criteriaOf
import com.sympauthy.business.audience.manager.AudienceManager
import com.sympauthy.business.audience.model.Audience
import com.sympauthy.business.claim.manager.CollectedClaimManager
import com.sympauthy.business.client.manager.ClientManager
import com.sympauthy.business.client.model.Client
import com.sympauthy.business.client.model.ClientReference
import com.sympauthy.business.collection.manager.InvitationCollectionManager.InvitationSummary
import com.sympauthy.business.collection.model.CollectionCriteria
import com.sympauthy.business.collection.model.PageParams
import com.sympauthy.business.invitation.manager.InvitationManager
import com.sympauthy.business.invitation.model.Invitation
import com.sympauthy.business.invitation.model.InvitationActor
import com.sympauthy.business.invitation.model.InvitationStatus
import com.sympauthy.business.user.model.UserWithIdentifierClaims
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class InvitationCollectionManagerTest {

    @MockK
    lateinit var invitationManager: InvitationManager

    @MockK
    lateinit var audienceManager: AudienceManager

    @MockK
    lateinit var clientManager: ClientManager

    @MockK
    lateinit var collectedClaimManager: CollectedClaimManager

    @InjectMockKs
    lateinit var invitationCollectionManager: InvitationCollectionManager

    private val createdAt: LocalDateTime = LocalDateTime.of(2025, 1, 1, 0, 0)

    private val adminId: UUID = UUID.fromString("00000000-0000-0000-0000-0000000000a1")

    private fun invitation(
        id: UUID = UUID.randomUUID(),
        audienceId: String = "default",
        status: InvitationStatus = InvitationStatus.PENDING,
        createdBy: InvitationActor = InvitationActor.Admin(adminId)
    ) = Invitation(
        id = id,
        audienceId = audienceId,
        tokenPrefix = "abcdefgh",
        claims = null,
        lockedClaims = emptyList(),
        note = null,
        status = status,
        createdBy = createdBy,
        consumedByUserId = null,
        createdAt = createdAt,
        expiresAt = createdAt.plusDays(7),
        consumedAt = null,
        revokedAt = null,
        revokedBy = null
    )

    private fun userWithIdentifierClaims() = UserWithIdentifierClaims(user = mockk(), identifierClaims = emptyList())

    private fun knownInvitations(vararg invitations: Invitation) {
        coEvery { invitationManager.findAll() } returns invitations.toList()
        knownClientReferences()
    }

    private fun knownClientReferences() {
        coEvery { clientManager.getClientReferences(any()) } answers {
            firstArg<Collection<String>>().associateWith { ClientReference(it, "Billing") }
        }
    }

    private val pending = invitation(id = id(1))
    private val revoked = invitation(id = id(2), status = InvitationStatus.REVOKED)
    private val otherAudience = invitation(id = id(3), audienceId = "other")

    private val firstPage = PageParams(page = 0, size = 20)

    @Test
    fun `listInvitations - Keep every invitation when the criteria name nothing`() = runTest {
        knownInvitations(pending, otherAudience)

        val result = invitationCollectionManager.listInvitations(criteriaOf(), firstPage)

        assertEquals(listOf(pending, otherAudience), result.items.map(InvitationSummary::invitation))
    }

    @Test
    fun `listInvitations - Keep the invitations of the audience the criterion names`() = runTest {
        knownInvitations(pending, otherAudience)

        val result = invitationCollectionManager.listInvitations(criteriaOf("audience_id" to "other"), firstPage)

        assertEquals(listOf(otherAudience), result.items.map(InvitationSummary::invitation))
    }

    @Test
    fun `listInvitations - Keep the invitations of the status the criterion names`() = runTest {
        knownInvitations(pending, revoked)

        val result = invitationCollectionManager.listInvitations(criteriaOf("status" to "revoked"), firstPage)

        assertEquals(listOf(revoked), result.items.map(InvitationSummary::invitation))
    }

    @Test
    fun `listInvitations - Keep the invitations both criteria name`() = runTest {
        val revokedInOtherAudience = invitation(id = id(4), audienceId = "other", status = InvitationStatus.REVOKED)
        knownInvitations(otherAudience, revokedInOtherAudience)

        val criteria = criteriaOf("audience_id" to "other", "status" to "revoked")
        val result = invitationCollectionManager.listInvitations(criteria, firstPage)

        assertEquals(listOf(revokedInOtherAudience), result.items.map(InvitationSummary::invitation))
    }

    @Test
    fun `listInvitations - Keep the invitations of one of the statuses a list names`() = runTest {
        knownInvitations(pending, revoked, otherAudience)

        val criteria = criteriaOf("status.in" to "revoked,consumed")
        val result = invitationCollectionManager.listInvitations(criteria, firstPage)

        assertEquals(listOf(revoked), result.items.map(InvitationSummary::invitation))
    }

    @Test
    fun `listInvitations - Keep the invitations created since the date a criterion names`() = runTest {
        val earlier = invitation(id = id(4)).copy(createdAt = createdAt.minusDays(2))
        knownInvitations(pending, earlier)

        val criteria = criteriaOf("created_at.gte" to createdAt.toString())
        val result = invitationCollectionManager.listInvitations(criteria, firstPage)

        assertEquals(listOf(pending), result.items.map(InvitationSummary::invitation))
    }

    @Test
    fun `listInvitations - Order by creation date, then by identifier`() = runTest {
        // Two of the three were created in the same instant, which is what the identifier separates.
        val tied = invitation(id = id(1))
        val tiedLater = invitation(id = id(2))
        val earlier = invitation(id = id(3)).copy(createdAt = createdAt.minusDays(1))
        knownInvitations(tiedLater, tied, earlier)

        val result = invitationCollectionManager.listInvitations(criteriaOf(), firstPage)

        assertEquals(listOf(earlier.id, tied.id, tiedLater.id), result.items.map { it.invitation.id })
    }

    @Test
    fun `listInvitations - Name the client that created an invitation, and no administrator`() = runTest {
        val byClient = invitation(id = id(4), createdBy = InvitationActor.Client("billing-web"))
        knownInvitations(pending, byClient)

        val result = invitationCollectionManager.listInvitations(criteriaOf(), firstPage)

        assertEquals(
            listOf(null, ClientReference("billing-web", "Billing")),
            result.items.map(InvitationSummary::createdByClient)
        )
    }

    @Test
    fun `listInvitations - Return the page the parameters name, out of everything the criteria kept`() = runTest {
        knownInvitations(pending, revoked, otherAudience)

        val result = invitationCollectionManager.listInvitations(criteriaOf(), PageParams(1, 2))

        assertEquals(1, result.items.size)
        assertEquals(1, result.page)
        assertEquals(2, result.size)
        assertEquals(3, result.total)
    }

    private fun id(last: Int): UUID = UUID.fromString("00000000-0000-0000-0000-00000000000$last")

    @Test
    fun `findInvitationOrNull - Answer null for an identifier no invitation has`() = runTest {
        coEvery { invitationManager.findByIdOrNull(id(1)) } returns null

        assertNull(invitationCollectionManager.findInvitationOrNull(id(1)))
    }

    @Test
    fun `findInvitationOrNull - Name the administrators who created and revoked it`() = runTest {
        val revokerId = id(5)
        val revokedByAdmin = invitation(id = id(1), status = InvitationStatus.REVOKED)
            .copy(revokedBy = InvitationActor.Admin(revokerId))
        val creator = userWithIdentifierClaims()
        val revoker = userWithIdentifierClaims()
        coEvery { invitationManager.findByIdOrNull(id(1)) } returns revokedByAdmin
        coEvery {
            collectedClaimManager.listUsersWithIdentifierClaims(listOf(adminId, revokerId))
        } returns mapOf(adminId to creator, revokerId to revoker)
        knownClientReferences()

        val detail = invitationCollectionManager.findInvitationOrNull(id(1))

        assertSame(creator, detail?.createdByUser)
        assertSame(revoker, detail?.revokedByUser)
        assertNull(detail?.createdByClient)
        assertNull(detail?.revokedByClient)
        assertNull(detail?.user)
    }

    @Test
    fun `findInvitationOrNull - Name the clients that created and revoked it`() = runTest {
        val byClient = invitation(
            id = id(1),
            status = InvitationStatus.REVOKED,
            createdBy = InvitationActor.Client("billing-web")
        ).copy(revokedBy = InvitationActor.Client("billing-web"))
        coEvery { invitationManager.findByIdOrNull(id(1)) } returns byClient
        coEvery { collectedClaimManager.listUsersWithIdentifierClaims(emptyList()) } returns emptyMap()
        knownClientReferences()

        val detail = invitationCollectionManager.findInvitationOrNull(id(1))

        assertEquals(ClientReference("billing-web", "Billing"), detail?.createdByClient)
        assertEquals(ClientReference("billing-web", "Billing"), detail?.revokedByClient)
        assertNull(detail?.createdByUser)
        assertNull(detail?.revokedByUser)
    }

    @Test
    fun `findInvitationOrNull - Name the person who signed up with it, and leave out an account no longer there`() =
        runTest {
            val consumerId = id(6)
            val consumed = invitation(id = id(1), status = InvitationStatus.CONSUMED)
                .copy(consumedByUserId = consumerId)
            val consumer = userWithIdentifierClaims()
            coEvery { invitationManager.findByIdOrNull(id(1)) } returns consumed
            coEvery {
                collectedClaimManager.listUsersWithIdentifierClaims(listOf(adminId, consumerId))
            } returns mapOf(consumerId to consumer)
            knownClientReferences()

            val detail = invitationCollectionManager.findInvitationOrNull(id(1))

            assertSame(consumer, detail?.user)
            assertNull(detail?.createdByUser)
        }

    @Test
    fun `revokeInvitation - Read who the invitation names before revoking it, and answer it revoked`() = runTest {
        val revokerId = id(5)
        val revoker = InvitationActor.Admin(revokerId)
        val revoked = pending.copy(status = InvitationStatus.REVOKED, revokedBy = revoker)
        val revokerUser = userWithIdentifierClaims()
        coEvery {
            collectedClaimManager.listUsersWithIdentifierClaims(listOf(adminId, revokerId))
        } returns mapOf(revokerId to revokerUser)
        knownClientReferences()
        coEvery { invitationManager.revokeInvitation(pending, revoker) } returns revoked

        val detail = invitationCollectionManager.revokeInvitation(pending, revoker)

        assertSame(revoked, detail.invitation)
        assertSame(revokerUser, detail.revokedByUser)
        coVerifyOrder {
            collectedClaimManager.listUsersWithIdentifierClaims(any())
            invitationManager.revokeInvitation(pending, revoker)
        }
    }

    @Test
    fun `revokeInvitation - Revoke nothing where reading who the invitation names fails`() = runTest {
        coEvery { collectedClaimManager.listUsersWithIdentifierClaims(any()) } throws IllegalStateException("read")

        assertThrows<IllegalStateException> {
            invitationCollectionManager.revokeInvitation(pending, InvitationActor.Admin(id(5)))
        }

        coVerify(exactly = 0) { invitationManager.revokeInvitation(any(), any()) }
    }

    @Test
    fun `listInvitationsCreatedBy - Read the invitations that client created, oldest first`() = runTest {
        val tied = invitation(id = id(1))
        val tiedLater = invitation(id = id(2))
        val earlier = invitation(id = id(3)).copy(createdAt = createdAt.minusDays(1))
        coEvery {
            invitationManager.findByCreatedBy(InvitationActor.Client("client"))
        } returns listOf(tiedLater, tied, earlier)

        val result = invitationCollectionManager.listInvitationsCreatedBy(
            mockk<Client> { every { id } returns "client" },
            invitationCollectionManager.clientCapabilities().criteriaOf(),
            firstPage
        )

        assertEquals(listOf(earlier.id, tied.id, tiedLater.id), result.items.map { it.id })
    }

    private suspend fun criteriaOf(
        vararg filters: Pair<String, String>,
        sort: String? = null,
        query: String? = null
    ): CollectionCriteria {
        every { audienceManager.listAudiences() } returns listOf(
            Audience(id = "default", tokenAudience = "default"),
            Audience(id = "other", tokenAudience = "other")
        )
        return invitationCollectionManager.capabilities().criteriaOf(*filters, sort = sort, query = query)
    }
}
