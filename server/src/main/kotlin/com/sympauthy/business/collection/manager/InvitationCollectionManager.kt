package com.sympauthy.business.collection.manager

import com.sympauthy.business.audience.manager.AudienceManager
import com.sympauthy.business.audience.model.Audience
import com.sympauthy.business.claim.manager.CollectedClaimManager
import com.sympauthy.business.client.manager.ClientManager
import com.sympauthy.business.client.model.Client
import com.sympauthy.business.client.model.ClientReference
import com.sympauthy.business.collection.model.CollectionCapabilities
import com.sympauthy.business.collection.model.CollectionCriteria
import com.sympauthy.business.collection.model.CollectionFieldType.DATE_TIME
import com.sympauthy.business.collection.model.CollectionFieldType.STRING
import com.sympauthy.business.collection.model.CollectionFields
import com.sympauthy.business.collection.model.CollectionFieldsBuilder
import com.sympauthy.business.collection.model.Page
import com.sympauthy.business.collection.model.PageParams
import com.sympauthy.business.collection.model.collectionFields
import com.sympauthy.business.collection.model.fieldValues
import com.sympauthy.business.collection.model.map
import com.sympauthy.business.invitation.manager.InvitationManager
import com.sympauthy.business.invitation.model.Invitation
import com.sympauthy.business.invitation.model.InvitationActor
import com.sympauthy.business.invitation.model.InvitationActorKind
import com.sympauthy.business.invitation.model.InvitationStatus
import com.sympauthy.business.invitation.model.clientIdOrNull
import com.sympauthy.business.invitation.model.userIdOrNull
import com.sympauthy.business.user.model.UserWithIdentifierClaims
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.*
import com.sympauthy.business.collection.model.CollectionFieldType.UUID as UUID_FIELD

/**
 * Manager responsible for filtering the invitations this authorization server issued.
 *
 * The rows are read whole and the criteria are a filter over what came back, as every other admin
 * collection does — see [UserCollectionManager] for the reason. The status the table stores is not the
 * status an invitation has, a pending one past its expiry date reading as expired, so it is the
 * mapped invitation that answers a criterion.
 *
 * **The two collections are two field sets over one concept.** An administrator sees who created an
 * invitation and which audience it is for; a client sees its own invitations, all of them created by
 * it and all of them for its own audience, so neither field says anything there.
 *
 * **A row of the administration collection names the client that created it, and the detail everyone the
 * invitation names.** The accounts are read for the one invitation an administrator opens, never for every
 * row of a page.
 *
 * **An administrator's revocation goes through here too**, though it is a write: what it answers is the detail
 * this manager assembles, and the reads that assemble it have to run before the revocation is written.
 */
@Singleton
class InvitationCollectionManager(
    @Inject private val invitationManager: InvitationManager,
    @Inject private val audienceManager: AudienceManager,
    @Inject private val clientManager: ClientManager,
    @Inject private val collectedClaimManager: CollectedClaimManager
) {

    /**
     * What the administration collection accepts, which is what it publishes about itself.
     */
    suspend fun capabilities(): CollectionCapabilities = adminFields().capabilities

    /**
     * What the client collection accepts.
     *
     * Nothing publishes it: what reads that surface is generated from the published specification, and
     * the values it would enumerate belong to the one client asking.
     */
    suspend fun clientCapabilities(): CollectionCapabilities = clientFields().capabilities

    /**
     * Read the page [pageParams] names of every [Invitation] [criteria] keep, each with the client that created it
     * where a client did.
     */
    suspend fun listInvitations(
        criteria: CollectionCriteria,
        pageParams: PageParams
    ): Page<InvitationSummary> {
        val page = adminFields().page(invitationManager.findAll(), criteria, pageParams)
        val clients = clientManager.getClientReferences(page.items.mapNotNull { it.createdBy.clientIdOrNull })
        return page.map { InvitationSummary(it, it.createdBy.clientIdOrNull?.let(clients::getValue)) }
    }

    /**
     * Read the invitation [id] with everyone it names, or null where no invitation holds that identifier.
     */
    suspend fun findInvitationOrNull(id: UUID): InvitationDetail? {
        val invitation = invitationManager.findByIdOrNull(id) ?: return null
        return fetchNames(invitation.createdBy, invitation.revokedBy, invitation.consumedByUserId)
            .detailOf(invitation)
    }

    /**
     * Revoke the [invitation] on behalf of [revokedBy], as [InvitationManager.revokeInvitation] does, and answer it
     * with everyone it names.
     *
     * Who it names is read before the revocation is written, so a read failing refuses the call before anything
     * is revoked rather than after. A pending invitation names nobody who signed up with it, so its creator and
     * [revokedBy] are all there is to read.
     */
    suspend fun revokeInvitation(invitation: Invitation, revokedBy: InvitationActor): InvitationDetail {
        val names = fetchNames(invitation.createdBy, revokedBy, consumedByUserId = null)
        return names.detailOf(invitationManager.revokeInvitation(invitation, revokedBy))
    }

    /**
     * Read the page [pageParams] names of the invitations [client] created that [criteria] keep.
     *
     * Who created them is not a criterion: it is the whole of what this caller may read.
     */
    suspend fun listInvitationsCreatedBy(
        client: Client,
        criteria: CollectionCriteria,
        pageParams: PageParams
    ): Page<Invitation> = clientFields()
        .page(invitationManager.findByCreatedBy(InvitationActor.Client(client.id)), criteria, pageParams)

    /**
     * Read the accounts of the administrators among [createdBy] and [revokedBy] and of [consumedByUserId], and the
     * clients among [createdBy] and [revokedBy].
     *
     * An account no longer there is left out, its identifier still on the invitation, and so is one a flow is
     * still signing up, for the reason [CollectedClaimManager.listUsersWithIdentifierClaims] leaves one out.
     */
    private suspend fun fetchNames(
        createdBy: InvitationActor,
        revokedBy: InvitationActor?,
        consumedByUserId: UUID?
    ): InvitationNames {
        val actors = listOfNotNull(createdBy, revokedBy)
        val users = collectedClaimManager.listUsersWithIdentifierClaims(
            actors.mapNotNull { it.userIdOrNull } + listOfNotNull(consumedByUserId)
        )
        val clients = clientManager.getClientReferences(actors.mapNotNull { it.clientIdOrNull })
        return InvitationNames(users, clients)
    }

    private suspend fun adminFields(): CollectionFields<Invitation> = collectionFields(
        uniqueKey = compareBy(Invitation::id)
    ) {
        common()
        enumeration(
            name = "audience_id",
            values = fieldValues("fields.audience_id", audienceManager.listAudiences().map(Audience::id)),
            sortable = true,
            read = Invitation::audienceId
        )
        enumeration<InvitationActorKind>(
            name = "created_by",
            key = "fields.invitation_created_by",
            sortable = true,
            read = { it.createdBy.kind }
        )
        field("created_by_id", STRING, key = "fields.client_id", read = { it.createdBy.id })
        defaultSort("created_at")
    }

    private suspend fun clientFields(): CollectionFields<Invitation> = collectionFields(
        uniqueKey = compareBy(Invitation::id)
    ) {
        common()
        defaultSort("created_at")
    }

    /**
     * The fields both collections offer, which is everything an invitation carries that neither the
     * caller's own identity nor its audience already answers.
     */
    private fun CollectionFieldsBuilder<Invitation>.common() {
        field("id", UUID_FIELD, key = "fields.invitation_id", read = Invitation::id)
        field("token_prefix", STRING, searchable = true, read = Invitation::tokenPrefix)
        enumeration<InvitationStatus>(
            name = "status",
            key = "fields.invitation_status",
            sortable = true,
            read = Invitation::status
        )
        field("note", STRING, nullable = true, searchable = true, read = Invitation::note)
        field("created_at", DATE_TIME, sortable = true, read = Invitation::createdAt)
        field("expires_at", DATE_TIME, sortable = true, read = Invitation::expiresAt)
        field("consumed_at", DATE_TIME, nullable = true, sortable = true, read = Invitation::consumedAt)
        field("revoked_at", DATE_TIME, nullable = true, sortable = true, read = Invitation::revokedAt)
        field(
            "consumed_by_user_id",
            UUID_FIELD,
            key = "fields.user_id",
            nullable = true,
            read = Invitation::consumedByUserId
        )
    }

    /**
     * One invitation of the administration collection, with the client that created it.
     *
     * [createdByClient] is absent unless a client created [invitation].
     */
    data class InvitationSummary(
        val invitation: Invitation,
        val createdByClient: ClientReference?
    )

    /**
     * One invitation, with the accounts and the clients it names.
     *
     * [createdByUser] and [revokedByUser] are the administrators who created and revoked [invitation], and
     * [createdByClient] and [revokedByClient] the clients that did; each is absent where another kind acted.
     * [user] is the account that signed up with it, absent unless it is consumed. An account is absent too
     * where it is no longer there.
     */
    data class InvitationDetail(
        val invitation: Invitation,
        val createdByUser: UserWithIdentifierClaims?,
        val createdByClient: ClientReference?,
        val revokedByUser: UserWithIdentifierClaims?,
        val revokedByClient: ClientReference?,
        val user: UserWithIdentifierClaims?
    )

    /**
     * The accounts and the clients read for an invitation, keyed by identifier, to answer its detail with.
     */
    private class InvitationNames(
        private val users: Map<UUID, UserWithIdentifierClaims>,
        private val clients: Map<String, ClientReference>
    ) {
        fun detailOf(invitation: Invitation) = InvitationDetail(
            invitation = invitation,
            createdByUser = invitation.createdBy.userIdOrNull?.let(users::get),
            createdByClient = invitation.createdBy.clientIdOrNull?.let(clients::getValue),
            revokedByUser = invitation.revokedBy?.userIdOrNull?.let(users::get),
            revokedByClient = invitation.revokedBy?.clientIdOrNull?.let(clients::getValue),
            user = invitation.consumedByUserId?.let(users::get)
        )
    }
}
