package com.sympauthy.business.invitation.mapper

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.invitation.model.Invitation
import com.sympauthy.business.invitation.model.InvitationCreatedBy
import com.sympauthy.business.invitation.model.InvitationRevokedBy
import com.sympauthy.business.invitation.model.InvitationStatus
import com.sympauthy.data.model.InvitationEntity
import jakarta.inject.Singleton
import java.time.LocalDateTime
import java.util.*

/**
 * Handle the mapping from the [InvitationEntity] to the [Invitation] business model.
 *
 * If the row holds a status, a creator or a revoker the model's enums do not name, no identifier, a revoker
 * without its identifier, or an administrator under an identifier that is not a user's, an internal
 * [BusinessException] "mapper.invitation.invalid_property" is thrown.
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
        val createdBy = try {
            InvitationCreatedBy.valueOf(entity.createdBy)
        } catch (_: IllegalArgumentException) {
            throw invalidBusinessException("createdBy")
        }
        if (createdBy == InvitationCreatedBy.ADMIN && !isUserId(entity.createdById)) {
            throw invalidBusinessException("createdById")
        }
        val revokedBy = entity.revokedBy?.let {
            try {
                InvitationRevokedBy.valueOf(it)
            } catch (_: IllegalArgumentException) {
                throw invalidBusinessException("revokedBy")
            }
        }
        val revokedById = when {
            revokedBy == null -> null
            entity.revokedById == null -> throw invalidBusinessException("revokedById")
            revokedBy == InvitationRevokedBy.ADMIN && !isUserId(entity.revokedById) ->
                throw invalidBusinessException("revokedById")

            else -> entity.revokedById
        }
        return Invitation(
            id = entity.id ?: throw invalidBusinessException("id"),
            audienceId = entity.audienceId,
            tokenPrefix = entity.tokenPrefix,
            claims = entity.claims,
            lockedClaims = entity.lockedClaims.toList(),
            note = entity.note,
            status = status,
            createdBy = createdBy,
            createdById = entity.createdById,
            consumedByUserId = entity.consumedByUserId,
            createdAt = entity.createdAt,
            expiresAt = entity.expiresAt,
            consumedAt = entity.consumedAt,
            revokedAt = entity.revokedAt,
            revokedBy = revokedBy,
            revokedById = revokedById,
        )
    }

    private fun isUserId(id: String): Boolean = try {
        UUID.fromString(id)
        true
    } catch (_: IllegalArgumentException) {
        false
    }

    private fun invalidBusinessException(invalidProperty: String): BusinessException {
        return internalBusinessExceptionOf(
            detailsId = "mapper.invitation.invalid_property",
            values = arrayOf("property" to invalidProperty)
        )
    }
}
