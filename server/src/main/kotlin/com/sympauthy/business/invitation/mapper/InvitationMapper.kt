package com.sympauthy.business.invitation.mapper

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.invitation.model.Invitation
import com.sympauthy.business.invitation.model.InvitationActor
import com.sympauthy.business.invitation.model.InvitationActorKind
import com.sympauthy.business.invitation.model.InvitationStatus
import com.sympauthy.data.invitation.InvitationEntity
import jakarta.inject.Singleton
import java.time.LocalDateTime
import java.util.*

/**
 * Handle the mapping from the [InvitationEntity] to the [Invitation] business model.
 *
 * An internal [BusinessException] "mapper.invitation.invalid_property" is thrown where the row holds a status or
 * a kind of creator or revoker the model's enums do not name, no identifier, an administrator under an identifier
 * that is not a user's, a revoker without its identifier or an identifier without its revoker, or a revoked status
 * with no revoker.
 */
@Singleton
class InvitationMapper {

    fun toInvitation(entity: InvitationEntity): Invitation {
        val rawStatus = try {
            InvitationStatus.valueOf(entity.status)
        } catch (_: IllegalArgumentException) {
            throw invalidBusinessException("status")
        }
        val status = when {
            rawStatus == InvitationStatus.PENDING
                    && entity.expiresAt.isBefore(LocalDateTime.now()) -> InvitationStatus.EXPIRED

            else -> rawStatus
        }
        val revokedBy = when {
            entity.revokedBy != null -> toActor(entity.revokedBy, entity.revokedById, "revokedBy")
            entity.revokedById != null -> throw invalidBusinessException("revokedById")
            rawStatus == InvitationStatus.REVOKED -> throw invalidBusinessException("revokedBy")
            else -> null
        }
        return Invitation(
            id = entity.id ?: throw invalidBusinessException("id"),
            audienceId = entity.audienceId,
            tokenPrefix = entity.tokenPrefix,
            claims = entity.claims,
            lockedClaims = entity.lockedClaims.toList(),
            note = entity.note,
            status = status,
            createdBy = toActor(entity.createdBy, entity.createdById, "createdBy"),
            consumedByUserId = entity.consumedByUserId,
            createdAt = entity.createdAt,
            expiresAt = entity.expiresAt,
            consumedAt = entity.consumedAt,
            revokedAt = entity.revokedAt,
            revokedBy = revokedBy,
        )
    }

    /**
     * The actor a row names by [rawKind] and [id], refused under [property] or its identifier's property.
     */
    private fun toActor(rawKind: String, id: String?, property: String): InvitationActor {
        val kind = try {
            InvitationActorKind.valueOf(rawKind)
        } catch (_: IllegalArgumentException) {
            throw invalidBusinessException(property)
        }
        val actorId = id ?: throw invalidBusinessException("${property}Id")
        return when (kind) {
            InvitationActorKind.ADMIN -> InvitationActor.Admin(
                userId = try {
                    UUID.fromString(actorId)
                } catch (_: IllegalArgumentException) {
                    throw invalidBusinessException("${property}Id")
                }
            )

            InvitationActorKind.CLIENT -> InvitationActor.Client(clientId = actorId)
            InvitationActorKind.BOOTSTRAP -> InvitationActor.Bootstrap(key = actorId)
        }
    }

    private fun invalidBusinessException(invalidProperty: String): BusinessException {
        return internalBusinessExceptionOf(
            detailsId = "mapper.invitation.invalid_property",
            values = arrayOf("property" to invalidProperty)
        )
    }
}
