package com.sympauthy.api.operator.admin.mapper

import com.sympauthy.api.operator.admin.resource.AdminCreatedInvitationResource
import com.sympauthy.api.operator.admin.resource.AdminInvitationActorResource
import com.sympauthy.api.operator.admin.resource.AdminInvitationDetailResource
import com.sympauthy.api.operator.admin.resource.AdminInvitationSummaryResource
import com.sympauthy.business.client.model.ClientReference
import com.sympauthy.business.collection.manager.InvitationCollectionManager.InvitationDetail
import com.sympauthy.business.collection.manager.InvitationCollectionManager.InvitationSummary
import com.sympauthy.business.invitation.model.Invitation
import com.sympauthy.business.user.model.UserWithIdentifierClaims
import com.sympauthy.platform.util.wireName
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Singleton
class AdminInvitationResourceMapper(
    @Inject private val userMapper: AdminUserResourceMapper
) {

    fun toSummaryResource(summary: InvitationSummary): AdminInvitationSummaryResource {
        val (invitation, createdByClient) = summary
        return AdminInvitationSummaryResource(
            invitationId = invitation.id,
            audienceId = invitation.audienceId,
            tokenPrefix = invitation.tokenPrefix,
            status = invitation.status.wireName,
            claims = invitation.claims,
            lockedClaims = invitation.lockedClaims.ifEmpty { null },
            note = invitation.note,
            createdBy = toActorResource(invitation.createdBy.wireName, invitation.createdById, null, createdByClient),
            createdAt = invitation.createdAt,
            expiresAt = invitation.expiresAt,
            userId = invitation.consumedByUserId,
            consumedAt = invitation.consumedAt,
            revokedAt = invitation.revokedAt,
        )
    }

    fun toDetailResource(detail: InvitationDetail): AdminInvitationDetailResource {
        val invitation = detail.invitation
        return AdminInvitationDetailResource(
            invitationId = invitation.id,
            audienceId = invitation.audienceId,
            tokenPrefix = invitation.tokenPrefix,
            status = invitation.status.wireName,
            claims = invitation.claims,
            lockedClaims = invitation.lockedClaims.ifEmpty { null },
            note = invitation.note,
            createdBy = toActorResource(
                invitation.createdBy.wireName, invitation.createdById, detail.createdByUser, detail.createdByClient
            ),
            createdAt = invitation.createdAt,
            expiresAt = invitation.expiresAt,
            user = detail.user?.let(userMapper::toResource),
            consumedAt = invitation.consumedAt,
            revokedAt = invitation.revokedAt,
            revokedBy = toRevokedByResource(detail),
        )
    }

    fun toCreatedResource(invitation: Invitation, rawToken: String): AdminCreatedInvitationResource {
        return AdminCreatedInvitationResource(
            invitationId = invitation.id,
            token = rawToken,
            audienceId = invitation.audienceId,
            status = invitation.status.wireName,
            claims = invitation.claims,
            lockedClaims = invitation.lockedClaims.ifEmpty { null },
            note = invitation.note,
            createdAt = invitation.createdAt,
            expiresAt = invitation.expiresAt,
        )
    }

    private fun toRevokedByResource(detail: InvitationDetail): AdminInvitationActorResource? {
        val revokedBy = detail.invitation.revokedBy ?: return null
        val revokedById = detail.invitation.revokedById ?: return null
        return toActorResource(revokedBy.wireName, revokedById, detail.revokedByUser, detail.revokedByClient)
    }

    private fun toActorResource(
        kind: String,
        id: String,
        user: UserWithIdentifierClaims?,
        client: ClientReference?
    ) = AdminInvitationActorResource(
        kind = kind,
        id = id,
        displayName = client?.displayName,
        user = user?.let(userMapper::toResource)
    )
}
