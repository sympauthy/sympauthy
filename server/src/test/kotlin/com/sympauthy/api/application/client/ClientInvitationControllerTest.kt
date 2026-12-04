package com.sympauthy.api.application.client

import com.sympauthy.api.application.client.mapper.ClientInvitationResourceMapper
import com.sympauthy.api.application.client.resource.ClientCreateInvitationInputResource
import com.sympauthy.api.application.client.resource.ClientCreatedInvitationResource
import com.sympauthy.api.application.client.resource.ClientInvitationResource
import com.sympauthy.api.exception.LocalizedHttpException
import com.sympauthy.api.util.collectionRequest
import com.sympauthy.api.util.defaultPaginationUtil
import com.sympauthy.api.util.noCapabilities
import com.sympauthy.business.audience.model.Audience
import com.sympauthy.business.claim.manager.ClaimAclManager
import com.sympauthy.business.claim.model.ClaimAclContext
import com.sympauthy.business.claim.model.ClaimAclTokenDoors
import com.sympauthy.business.client.model.Client
import com.sympauthy.business.collection.manager.InvitationCollectionManager
import com.sympauthy.business.collection.model.Page
import com.sympauthy.business.collection.model.PageParams
import com.sympauthy.business.invitation.manager.InvitationManager
import com.sympauthy.business.invitation.model.Invitation
import com.sympauthy.business.invitation.model.InvitationActor
import com.sympauthy.business.invitation.model.InvitationStatus
import com.sympauthy.business.scope.model.ClientScope
import com.sympauthy.business.token.model.AuthenticationToken
import com.sympauthy.security.ClientAuthentication
import io.micronaut.http.HttpStatus
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class ClientInvitationControllerTest {

    @MockK
    lateinit var invitationManager: InvitationManager

    @MockK
    lateinit var claimAclManager: ClaimAclManager

    @MockK
    lateinit var invitationCollectionManager: InvitationCollectionManager

    @MockK
    lateinit var invitationMapper: ClientInvitationResourceMapper

    @Suppress("unused")
    private val paginationUtil = defaultPaginationUtil()

    @InjectMockKs
    lateinit var controller: ClientInvitationController

    private val createdAt: LocalDateTime = LocalDateTime.of(2025, 1, 1, 0, 0)

    private fun clientAuthentication(
        client: Client,
        vararg scopes: String,
        token: AuthenticationToken = mockk()
    ): ClientAuthentication = ClientAuthentication(token, client, scopes.map(::ClientScope))

    private fun id(last: Int): UUID = UUID.fromString("00000000-0000-0000-0000-00000000000$last")

    private fun invitation(id: UUID, createdAt: LocalDateTime) = Invitation(
        id = id,
        audienceId = "default",
        tokenPrefix = "abcdefgh",
        claims = null,
        lockedClaims = emptyList(),
        note = null,
        status = InvitationStatus.PENDING,
        createdBy = InvitationActor.Client("client"),
        consumedByUserId = null,
        createdAt = createdAt,
        expiresAt = createdAt.plusDays(7),
        consumedAt = null,
        revokedAt = null,
        revokedBy = null
    )

    private fun createdResource(invitationId: UUID) = ClientCreatedInvitationResource(
        invitationId = invitationId,
        token = "raw-token",
        status = "pending",
        claims = null,
        lockedClaims = null,
        note = null,
        createdAt = createdAt,
        expiresAt = createdAt.plusDays(7)
    )

    private fun mockResource(invitationId: UUID) = ClientInvitationResource(
        invitationId = invitationId,
        tokenPrefix = "abcdefgh",
        status = "pending",
        claims = null,
        lockedClaims = null,
        note = null,
        createdAt = createdAt,
        expiresAt = createdAt.plusDays(7),
        userId = null,
        consumedAt = null
    )

    /**
     * Nothing in the request names an audience, so the stub matching the client's own is the assertion: a
     * controller taking it from anywhere else reaches no stub at all. Refusing a claim that names another
     * audience is [com.sympauthy.business.invitation.manager.InvitationManager]'s, and is proved there.
     */
    @Test
    fun `createInvitation - Hold the pre-assigned claims to the authenticated client's own audience`() = runTest {
        val invitation = invitation(id(1), createdAt)
        val resource = createdResource(invitation.id)
        val claims = mapOf("custom_region" to "eu-west")

        val clientAudience = Audience(id = "default", tokenAudience = "https://default.example.com")

        val client = mockk<Client> {
            every { id } returns "client"
            every { audience } returns clientAudience
        }
        val doors = mockk<ClaimAclTokenDoors>()
        every {
            claimAclManager.getTokenDoors(
                ClaimAclContext(
                    client = client,
                    consentedScopes = emptyList(),
                    grantedScopes = listOf("invitations:write", "users:claims:write"),
                    authenticationDate = null,
                    bound = false
                ),
                any()
            )
        } returns doors
        coEvery {
            invitationManager.createInvitation(
                audience = clientAudience,
                claims = claims,
                lockedClaims = null,
                note = "welcome",
                expiresAt = null,
                createdBy = InvitationActor.Client("client"),
                doors = doors,
            )
        } returns (invitation to "raw-token")
        every { invitationMapper.toCreatedResource(invitation, "raw-token") } returns resource

        val result = controller.createInvitation(
            clientAuthentication(
                client, "invitations:write", "users:claims:write", token = mockk { every { dpopJkt } returns null }
            ),
            ClientCreateInvitationInputResource(expiresAt = null, claims = claims, note = "welcome"),
        )

        assertSame(resource, result)
    }

    @Test
    fun `createInvitation - Refuse an expires_at carrying a zone before asking the manager`() = runTest {
        val exception = assertThrows<LocalizedHttpException> {
            controller.createInvitation(
                ClientAuthentication(mockk(), mockk(), emptyList()),
                ClientCreateInvitationInputResource(expiresAt = "2026-12-01T00:00:00Z", claims = null, note = null),
            )
        }

        assertEquals("invitation.expires_at.malformed", exception.detailsId)
    }

    @Test
    fun `revokeInvitation - Revoke the invitation as the authenticated client`() = runTest {
        val pending = invitation(id(1), createdAt)
        val revoked = pending.copy(status = InvitationStatus.REVOKED)
        val resource = mockResource(pending.id)
        val authentication = clientAuthentication(
            mockk(), "invitations:write", token = mockk { every { grant.clientId } returns "client" }
        )

        coEvery { invitationManager.findByIdOrNull(pending.id) } returns pending
        coEvery { invitationManager.revokeInvitation(pending, InvitationActor.Client("client")) } returns revoked
        every { invitationMapper.toResource(revoked) } returns resource

        assertSame(resource, controller.revokeInvitation(authentication, pending.id))
    }

    @Test
    fun `revokeInvitation - Answer not_found for a bootstrap invitation whose key is the client's identifier`() =
        runTest {
            val bootstrap = invitation(id(1), createdAt).copy(createdBy = InvitationActor.Bootstrap("client"))
            val authentication = clientAuthentication(
                mockk(), "invitations:write", token = mockk { every { grant.clientId } returns "client" }
            )

            coEvery { invitationManager.findByIdOrNull(bootstrap.id) } returns bootstrap

            // The revoke is left unstubbed on purpose: reaching the assertion is proof it was never asked.
            val exception = assertThrows<LocalizedHttpException> {
                controller.revokeInvitation(authentication, bootstrap.id)
            }

            assertEquals(HttpStatus.NOT_FOUND, exception.status)
        }

    @Test
    fun `listInvitations - Map every invitation the page holds, and publish the page it came in`() = runTest {
        val invitation = invitation(id(1), createdAt)
        val resource = mockResource(invitation.id)
        val client = mockk<Client>()
        val authentication = clientAuthentication(client)

        coEvery { invitationCollectionManager.clientCapabilities() } returns noCapabilities()
        coEvery {
            invitationCollectionManager.listInvitationsCreatedBy(client, any(), PageParams(0, 20))
        } returns Page(items = listOf(invitation), page = 3, size = 7, total = 42)
        every { invitationMapper.toResource(invitation) } returns resource

        val result = controller.listInvitations(
            collectionRequest(), authentication, null, null, null, null
        )

        assertSame(resource, result.invitations.single())
        assertEquals(3, result.page)
        assertEquals(7, result.size)
        assertEquals(42, result.total)
    }
}
