package com.sympauthy.business.invitation.mapper

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.invitation.model.InvitationActor
import com.sympauthy.business.invitation.model.InvitationActorKind
import com.sympauthy.business.invitation.model.InvitationStatus
import com.sympauthy.data.invitation.InvitationEntity
import io.micronaut.http.HttpStatus.INTERNAL_SERVER_ERROR
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.LocalDateTime
import java.util.*

class InvitationMapperTest {

    private val mapper = InvitationMapper()

    @Test
    fun `toInvitation - maps all fields`() {
        val id = UUID.randomUUID()
        val createdByUserId = UUID.randomUUID()
        val consumedByUserId = UUID.randomUUID()
        val createdAt = LocalDateTime.now().minusHours(1)
        val expiresAt = LocalDateTime.now().plusDays(1)
        val consumedAt = LocalDateTime.now().minusMinutes(5)
        val entity = entity(
            id = id,
            claims = mapOf("email" to "user@test.com"),
            note = "note",
            createdById = createdByUserId.toString(),
            consumedByUserId = consumedByUserId,
            createdAt = createdAt,
            expiresAt = expiresAt,
            consumedAt = consumedAt,
        )

        val invitation = mapper.toInvitation(entity)

        assertEquals(id, invitation.id)
        assertEquals("audience", invitation.audienceId)
        assertEquals("prefix", invitation.tokenPrefix)
        assertEquals(mapOf("email" to "user@test.com"), invitation.claims)
        assertEquals("note", invitation.note)
        assertEquals(InvitationStatus.PENDING, invitation.status)
        assertEquals(InvitationActor.Admin(createdByUserId), invitation.createdBy)
        assertEquals(consumedByUserId, invitation.consumedByUserId)
        assertEquals(createdAt, invitation.createdAt)
        assertEquals(expiresAt, invitation.expiresAt)
        assertEquals(consumedAt, invitation.consumedAt)
        assertNull(invitation.revokedAt)
        assertNull(invitation.revokedBy)
    }

    @Test
    fun `toInvitation - maps a client and a bootstrap invitation as what created and revoked it`() {
        val entity = entity(
            status = InvitationStatus.REVOKED,
            rawCreatedBy = InvitationActorKind.CLIENT.name,
            createdById = "billing-web",
            revokedAt = LocalDateTime.now().minusMinutes(2),
            rawRevokedBy = InvitationActorKind.BOOTSTRAP.name,
            revokedById = "first-admin",
        )

        val invitation = mapper.toInvitation(entity)

        assertEquals(InvitationActor.Client("billing-web"), invitation.createdBy)
        assertEquals(InvitationActor.Bootstrap("first-admin"), invitation.revokedBy)
    }

    @Test
    fun `toInvitation - maps a pending invitation past its expiry as expired`() {
        val entity = entity(
            status = InvitationStatus.PENDING,
            expiresAt = LocalDateTime.now().minusMinutes(1),
        )

        val invitation = mapper.toInvitation(entity)

        assertEquals(InvitationStatus.EXPIRED, invitation.status)
    }

    @Test
    fun `toInvitation - leaves a revoked invitation past its expiry revoked`() {
        val entity = entity(
            status = InvitationStatus.REVOKED,
            expiresAt = LocalDateTime.now().minusMinutes(1),
            revokedAt = LocalDateTime.now().minusMinutes(2),
            rawRevokedBy = InvitationActorKind.CLIENT.name,
            revokedById = "billing-web",
        )

        val invitation = mapper.toInvitation(entity)

        assertEquals(InvitationStatus.REVOKED, invitation.status)
    }

    @Test
    fun `toInvitation - throws when entity has no id`() {
        assertRefused(entity(id = null), "id")
    }

    @Test
    fun `toInvitation - throws when status is unknown`() {
        assertRefused(entity(rawStatus = "UNKNOWN"), "status")
    }

    @Test
    fun `toInvitation - throws when createdBy is unknown`() {
        assertRefused(entity(rawCreatedBy = "UNKNOWN"), "createdBy")
    }

    @Test
    fun `toInvitation - throws when an administrator created it under an identifier that is no user's`() {
        assertRefused(entity(rawCreatedBy = InvitationActorKind.ADMIN.name, createdById = "admin"), "createdById")
    }

    @Test
    fun `toInvitation - throws when revokedBy is unknown`() {
        assertRefused(entity(rawRevokedBy = "UNKNOWN", revokedById = "client"), "revokedBy")
    }

    @Test
    fun `toInvitation - throws when a revoker has no identifier`() {
        assertRefused(entity(rawRevokedBy = InvitationActorKind.CLIENT.name, revokedById = null), "revokedById")
    }

    @Test
    fun `toInvitation - throws when an administrator revoked it under an identifier that is no user's`() {
        assertRefused(entity(rawRevokedBy = InvitationActorKind.ADMIN.name, revokedById = "admin"), "revokedById")
    }

    @Test
    fun `toInvitation - throws when a revoker's identifier comes without the revoker`() {
        assertRefused(entity(rawRevokedBy = null, revokedById = "client"), "revokedById")
    }

    @Test
    fun `toInvitation - throws when a revoked invitation names no revoker`() {
        val entity = entity(status = InvitationStatus.REVOKED, revokedAt = LocalDateTime.now().minusMinutes(2))

        assertRefused(entity, "revokedBy")
    }

    private fun assertRefused(entity: InvitationEntity, property: String) {
        val exception = assertThrows<BusinessException> {
            mapper.toInvitation(entity)
        }
        assertEquals("mapper.invitation.invalid_property", exception.detailsId)
        assertEquals(property, exception.values["property"])
        assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
    }

    private fun entity(
        id: UUID? = UUID.randomUUID(),
        status: InvitationStatus = InvitationStatus.PENDING,
        rawStatus: String = status.name,
        rawCreatedBy: String = InvitationActorKind.ADMIN.name,
        claims: Map<String, String>? = null,
        note: String? = null,
        createdById: String = UUID.randomUUID().toString(),
        consumedByUserId: UUID? = null,
        createdAt: LocalDateTime = LocalDateTime.now().minusHours(1),
        expiresAt: LocalDateTime = LocalDateTime.now().plusDays(1),
        consumedAt: LocalDateTime? = null,
        revokedAt: LocalDateTime? = null,
        rawRevokedBy: String? = null,
        revokedById: String? = null,
    ): InvitationEntity {
        return InvitationEntity(
            audienceId = "audience",
            tokenLookupHash = ByteArray(0),
            hashedToken = ByteArray(0),
            salt = ByteArray(0),
            tokenPrefix = "prefix",
            claims = claims,
            note = note,
            status = rawStatus,
            createdBy = rawCreatedBy,
            createdById = createdById,
            consumedByUserId = consumedByUserId,
            createdAt = createdAt,
            expiresAt = expiresAt,
            consumedAt = consumedAt,
            revokedAt = revokedAt,
            revokedBy = rawRevokedBy,
            revokedById = revokedById,
        ).apply { this.id = id }
    }
}
