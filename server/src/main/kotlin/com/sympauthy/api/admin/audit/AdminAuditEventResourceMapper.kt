package com.sympauthy.api.admin.audit

import com.sympauthy.api.admin.client.AdminClientResourceMapper
import com.sympauthy.api.admin.user.AdminUserResourceMapper
import com.sympauthy.business.audit.AuditCause
import com.sympauthy.business.audit.AuditSubject
import com.sympauthy.business.collection.AuditEventCollectionManager.AuditEventWithReferences
import com.sympauthy.platform.wireName
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Singleton
class AdminAuditEventResourceMapper(
    @Inject private val userMapper: AdminUserResourceMapper,
    @Inject private val clientMapper: AdminClientResourceMapper
) {

    fun toResource(eventWithReferences: AuditEventWithReferences): AdminAuditEventResource {
        val event = eventWithReferences.event
        return AdminAuditEventResource(
            id = event.id,
            time = event.time,
            type = event.activity.wireName,
            status = event.status.wireName,
            reason = event.failure?.statusDetail,
            about = toAboutResource(eventWithReferences),
            actor = event.actor?.let { toActorResource(it, eventWithReferences) },
            client = eventWithReferences.client?.let(clientMapper::toReferenceResource),
            address = event.address
        )
    }

    private fun toAboutResource(eventWithReferences: AuditEventWithReferences) =
        when (val about = eventWithReferences.event.about) {
            is AuditSubject.User -> AdminAuditEventAboutResource(
                kind = USER,
                id = about.userId.toString(),
                displayName = null,
                user = eventWithReferences.aboutUser?.let(userMapper::toResource)
            )
            is AuditSubject.Client -> AdminAuditEventAboutResource(
                kind = CLIENT,
                id = about.clientId,
                displayName = eventWithReferences.aboutClient?.displayName,
                user = null
            )
            is AuditSubject.Invitation -> AdminAuditEventAboutResource(
                kind = INVITATION,
                id = about.invitationId.toString(),
                displayName = null,
                user = null
            )
        }

    /**
     * Publish [actor], with the account and the client [eventWithReferences] read for it.
     *
     * The account is named by its id whether or not it could be read, so a person acting through a client never
     * reads as the client acting alone. The server holds `server` and nothing else, so a console tells it apart
     * from a client named `sympauthy`.
     */
    private fun toActorResource(actor: AuditCause, eventWithReferences: AuditEventWithReferences) =
        AdminAuditEventActorResource(
            userId = actor.userId,
            user = eventWithReferences.actorUser?.let(userMapper::toResource),
            client = eventWithReferences.actorClient?.let(clientMapper::toReferenceResource),
            server = true.takeIf { actor == AuditCause.Server }
        )

    private companion object {
        const val USER = "user"
        const val CLIENT = "client"
        const val INVITATION = "invitation"
    }
}
