package com.sympauthy.api.operator.admin.mapper

import com.sympauthy.api.operator.admin.resource.AdminCreatedInvitationResource
import com.sympauthy.api.operator.admin.resource.AdminInvitationActorResource
import com.sympauthy.api.operator.admin.resource.AdminInvitationDetailResource
import com.sympauthy.api.operator.admin.resource.AdminInvitationSummaryResource
import com.sympauthy.business.client.model.ClientReference
import com.sympauthy.business.collection.manager.InvitationCollectionManager.InvitationDetail
import com.sympauthy.business.collection.manager.InvitationCollectionManager.InvitationSummary
import com.sympauthy.business.invitation.model.Invitation
import com.sympauthy.business.invitation.model.InvitationActor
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
            createdBy = toActorResource(invitation.createdBy, null, createdByClient),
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
            createdBy = toActorResource(invitation.createdBy, detail.createdByUser, detail.createdByClient),
            createdAt = invitation.createdAt,
            expiresAt = invitation.expiresAt,
            user = detail.user?.let(userMapper::toResource),
            consumedAt = invitation.consumedAt,
            revokedAt = invitation.revokedAt,
            revokedBy = invitation.revokedBy?.let { toActorResource(it, detail.revokedByUser, detail.revokedByClient) },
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

    /**
     * Publish [actor], with the [user] or the [client] read for it where it is an administrator or a client.
     */
    private fun toActorResource(
        actor: InvitationActor,
        user: UserWithIdentifierClaims?,
        client: ClientReference?
    ) = AdminInvitationActorResource(
        kind = actor.kind.wireName,
        id = actor.id,
        displayName = client?.displayName,
        user = user?.let(userMapper::toResource)
    )
}
