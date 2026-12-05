package com.sympauthy.business.claim.manager

import com.sympauthy.business.audience.model.Audience
import com.sympauthy.business.authorization.model.RequestedClaims
import com.sympauthy.business.claim.model.ClaimAclTokenDoors
import com.sympauthy.business.claim.model.ClaimPublicationPlace
import com.sympauthy.business.claim.model.CollectedClaim
import com.sympauthy.business.claim.model.CollectedClaimUpdate
import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.client.model.Client
import com.sympauthy.business.flow.model.CancelledInteractiveFlowSession
import com.sympauthy.business.flow.model.CompletedInteractiveFlowSession
import com.sympauthy.business.flow.model.FailedInteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.type.oauth2authorize.manager.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.user.model.User
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.*

/**
 * Manages access to collected claims with consent-based scope filtering.
 *
 * Unlike [CollectedClaimManager] which provides unrestricted access for admin and internal use, this
 * manager filters claims on the door a read or write came through and the context it was made in. There are
 * three, and each has a read of its own: the interactive flow, where the person is on this server's own pages
 * having just authenticated; the person's own access token; and a client acting on their behalf. A door is
 * read by none of the others — `docs/design/claims.md` is where they are told apart,
 * [com.sympauthy.business.claim.model.ClaimAcl] is where each is a property, and [ClaimAclManager] is
 * what evaluates one.
 *
 * A read or a write through a token takes the [ClaimAclTokenDoors] it is answered through, never the
 * [com.sympauthy.business.claim.model.ClaimAclContext] they are built in, so a caller answering more than
 * one of them from one token builds the doors once and passes the same ones to each.
 */
@Singleton
class ConsentAwareCollectedClaimManager(
    @Inject private val claimManager: ClaimManager,
    @Inject private val consentAwareClaimManager: ConsentAwareClaimManager,
    @Inject private val collectedClaimManager: CollectedClaimManager,
    @Inject private val authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager,
    @Inject private val claimAclManager: ClaimAclManager
) {

    /**
     * Return the list of [CollectedClaim] collected from the user identified by [userId] and readable
     * by the end-user through their own access token, through [doors].
     *
     * [audienceId] is the audience the answer is for: a claim restricted to another one is left out, and a
     * claim restricted to none is answered whatever the audience. It is not optional, because the consented
     * scopes the [doors] were built in are not: consent is recorded per audience, so scopes a person consented
     * to are always some audience's and the caller holding them knows which.
     *
     * Use this method when the caller is the end-user themselves and there is no client authentication.
     */
    suspend fun findByUserIdAndReadableByPerson(
        userId: UUID,
        audienceId: String,
        doors: ClaimAclTokenDoors
    ): List<CollectedClaim> {
        return collectedClaimManager.findByUserId(userId).filter {
            it.claim.belongsToAudience(audienceId) && doors.canBeReadByPerson(it.claim)
        }
    }

    /**
     * Return the list of [CollectedClaim] collected from the user identified by [userId] and readable
     * by a client through [doors].
     *
     * [audienceId] is the audience the answer is for: a claim restricted to another one is left out, and a
     * claim restricted to none is answered whatever the audience. It is not optional, because the consented
     * scopes the [doors] were built in are not: consent is recorded per audience, so scopes a person consented
     * to are always some audience's and the caller holding them knows which.
     */
    suspend fun findByUserIdAndReadableByClient(
        userId: UUID,
        audienceId: String,
        doors: ClaimAclTokenDoors
    ): List<CollectedClaim> {
        return collectedClaimManager.findByUserId(userId).filter {
            it.claim.belongsToAudience(audienceId) && doors.canBeReadByClient(it.claim)
        }
    }

    /**
     * Return the list of [CollectedClaim] collected from the user identified by [userId] that a client may
     * read, per [findByUserIdAndReadableByClient], and that the deployment publishes in [place].
     *
     * The two questions are asked in that order, so this only ever narrows what the ACL permitted: a claim
     * the ACL refuses reaches no [place], whatever its file says.
     *
     * It is the client's door of the ACL that is asked, for every [place] that answers a client: an id
     * token and an access token are issued to one, and an introspection response is answered to one.
     * `/userinfo` is not among them and reads [findByUserIdAndReadableByPerson] instead, because that
     * endpoint is not client-authenticated.
     *
     * [requestedClaims] is what the `claims` request parameter of the authorization named, and it is asked
     * third and last: it can open a channel the claim's `published-in-when-requested` names and it can do
     * nothing else, so a claim this caller may not read or that belongs to another audience is absent
     * however the request named it. A caller with no request behind it passes [RequestedClaims.NONE] and
     * gets what the deployment publishes for every request.
     */
    suspend fun findByUserIdAndReadableByClientAndPublishedIn(
        userId: UUID,
        audienceId: String,
        place: ClaimPublicationPlace,
        doors: ClaimAclTokenDoors,
        requestedClaims: RequestedClaims = RequestedClaims.NONE
    ): List<CollectedClaim> {
        return findByUserIdAndReadableByClient(
            userId = userId,
            audienceId = audienceId,
            doors = doors
        ).filter { it.claim.isPublishedIn(place, requestedClaims) }
    }

    /**
     * Return the list of [CollectedClaim] collected from the user identified by [userId] that the interactive
     * flow the [client] started collects, given the [consentedScopes].
     *
     * The audience of the [client] is the audience the answer is for: a claim restricted to another one is
     * left out, and a claim restricted to none is answered whatever the audience. Consent is recorded per
     * audience, so [consentedScopes] are that audience's.
     *
     * The flow collects a claim at one of two steps, and this answers for both: an identifier claim, collected
     * by the sign-up, whatever the ACL says, and every other claim through the flow's own door of the ACL — the
     * audience's, and opened to this flow. `docs/design/claims.md` is why.
     *
     * No token is behind this: the person is on this server's own pages having just authenticated. A caller
     * reading through a client's door instead gets less than the flow offered, and a claim a deployment
     * collects and discloses to no client reads back as never collected.
     */
    suspend fun findByUserIdAndCollectedInFlow(
        userId: UUID,
        client: Client,
        consentedScopes: List<String>
    ): List<CollectedClaim> {
        val identifierClaims = claimManager.listIdentifierClaims().toSet()
        val doors = claimAclManager.getFlowDoors(client, consentedScopes)
        return collectedClaimManager.findByUserId(userId).filter {
            it.claim in identifierClaims ||
                    (it.claim.belongsToAudience(client.audience.id) && doors.isCollectedInFlow(it.claim))
        }
    }

    /**
     * Return the list of [CollectedClaim] collected from the end-user associated to the [session].
     *
     * The claims the flow collects, per [findByUserIdAndCollectedInFlow], within the consented scopes of the
     * session's OAuth2 record and for the client that started that authorization.
     */
    suspend fun findBySession(
        session: InteractiveFlowSession
    ): List<CollectedClaim> {
        return when (session) {
            is FailedInteractiveFlowSession, is CancelledInteractiveFlowSession -> emptyList()
            is OnGoingInteractiveFlowSession -> {
                val userId = session.userId ?: return emptyList()
                val oauth2 = authorizationManager.fetchOAuth2(session)
                val consentedScopes = oauth2.consentedScopes ?: return emptyList()
                findByUserIdAndCollectedInFlow(
                    userId = userId,
                    client = authorizationManager.getClient(oauth2),
                    consentedScopes = consentedScopes
                )
            }

            is CompletedInteractiveFlowSession -> {
                val oauth2 = authorizationManager.fetchOAuth2(session)
                val consentedScopes = oauth2.consentedScopes ?: return emptyList()
                findByUserIdAndCollectedInFlow(
                    userId = session.userId,
                    client = authorizationManager.getClient(oauth2),
                    consentedScopes = consentedScopes
                )
            }
        }
    }

    /**
     * Return the claims this flow holds the end-user to that have not been collected yet, in a flow the [client]
     * started and given the [consentedScopes] — the identifier claims first, then the required ones, each in the
     * order the configuration declares it, and none once every one is collected. There are two kinds of them, and
     * each arrives by a rule of its own.
     *
     * **An identifier claim is held to whatever its file says**: neither `required`, nor the flow's own door,
     * nor the consented scopes are asked of one.
     *
     * **A required claim is one of two things at once**: it belongs to the audience of the [client], and the
     * flow's door of it is open to this flow. A required claim that door shuts, or restricted to another
     * audience, is not considered. `docs/design/claims.md` holds why of both.
     *
     * [collectedClaims] holds at least the claims the flow collects, per [findByUserIdAndCollectedInFlow].
     * A caller handing over a narrower list answers a claim it was never given as missing, and the step this
     * gates is then served again however many times the person submits the value. It may hold more than this
     * answer turns on, which makes no claim look collected that is not.
     *
     * **A claim is collected where it holds a value, not where it holds a row**: a blank submission writes a
     * row holding null — see [CollectedClaimUpdate] — and an identifier claim cleared so is a missing one.
     */
    fun listMissingIdentifierAndRequiredClaimsInFlow(
        collectedClaims: List<CollectedClaim>,
        client: Client,
        consentedScopes: List<String>
    ): List<EnabledClaim> {
        val identifierClaims = claimManager.listIdentifierClaims().toSet()
        val doors = claimAclManager.getFlowDoors(client, consentedScopes)
        // The required half leaves identifier claims to the first term rather than answering them twice. It
        // does not change the answer; it is what keeps the flow's own door unasked of an identifier claim,
        // which is the rule ClaimAcl.collectedInFlow states.
        val heldToClaims = identifierClaims + claimManager.listRequiredClaims()
            .filter { it !in identifierClaims }
            .filter { it.belongsToAudience(client.audience.id) && doors.isCollectedInFlow(it) }
        val claimsHoldingAValue = collectedClaims.filter { it.value != null }.map { it.claim }.toSet()
        return heldToClaims.filter { it !in claimsHoldingAValue }
    }

    /**
     * Update the claims collected for the [user] during the authorization flow the [client] started.
     *
     * Only updates targeting claims the flow collects (non-identifier, of the client's audience and opened to
     * this flow given the [consentedScopes]) are applied. Other updates are silently ignored — a flow may only
     * write what it was entitled to ask for.
     */
    suspend fun updateInFlow(
        user: User,
        client: Client,
        updates: List<CollectedClaimUpdate>,
        consentedScopes: List<String>
    ): List<CollectedClaim> {
        val collectableClaims = consentAwareClaimManager.listClaimsCollectedInFlowWithScopes(
            client = client,
            consentedScopes = consentedScopes
        )
        val applicableUpdates = updates.filter { it.claim in collectableClaims }
        return collectedClaimManager.applyUpdates(user, applicableUpdates)
    }

    /**
     * Update the claims collected for the [user] on behalf of a client of the [audience].
     *
     * Only claims of that audience and writable by a client through [doors] are applied. Updates
     * targeting any other claim are silently ignored.
     * Returns all claims of that audience readable by the client presenting it, which is not the same set:
     * a claim the client may write and may not read is applied and left out of the answer.
     *
     * A claim restricted to another audience is neither written nor answered, as `docs/design/claims.md`
     * has it.
     *
     * **An identifier claim is left out whatever the scopes**, which is the rule [updateInFlow] already gets
     * from [ConsentAwareClaimManager.listClaimsCollectedInFlowWithScopes]; `docs/design/claims.md` is why. The
     * surface says so rather than silently dropping it: see `ClientUserClaimController.updateUserClaims`.
     */
    suspend fun updateByClient(
        user: User,
        audience: Audience,
        updates: List<CollectedClaimUpdate>,
        doors: ClaimAclTokenDoors
    ): List<CollectedClaim> = applyUpdatesThroughDoors(
        user = user,
        audienceId = audience.id,
        updates = updates,
        canBeWritten = doors::canBeWrittenByClient,
        canBeRead = doors::canBeReadByClient
    )

    /**
     * Update the claims collected for the [user] through their own access token, issued for the audience
     * [audienceId].
     *
     * Only claims of that audience and writable by the person through [doors] are applied. Updates
     * targeting any other claim are silently ignored.
     * Returns all claims of that audience the person may read through the same token, which is not the same
     * set: a claim the person may write and may not read is applied and left out of the answer.
     *
     * The person's write door is the one asked, and never the flow's: the flow collects from a person on this
     * server's own pages having just authenticated, and a bearer token says nothing of the kind — see
     * [com.sympauthy.business.claim.model.ClaimAcl.writableByPerson].
     *
     * **An identifier claim is left out whatever the ACL says**, as [updateByClient] leaves it out.
     */
    suspend fun updateByPerson(
        user: User,
        audienceId: String,
        updates: List<CollectedClaimUpdate>,
        doors: ClaimAclTokenDoors
    ): List<CollectedClaim> = applyUpdatesThroughDoors(
        user = user,
        audienceId = audienceId,
        updates = updates,
        canBeWritten = doors::canBeWrittenByPerson,
        canBeRead = doors::canBeReadByPerson
    )

    /**
     * Apply the [updates] that are not of an identifier claim, are of the audience [audienceId], and that
     * [canBeWritten] lets through, then answer the [user]'s claims of that audience that [canBeRead] lets
     * through.
     */
    private suspend fun applyUpdatesThroughDoors(
        user: User,
        audienceId: String,
        updates: List<CollectedClaimUpdate>,
        canBeWritten: (EnabledClaim) -> Boolean,
        canBeRead: (EnabledClaim) -> Boolean
    ): List<CollectedClaim> {
        val identifierClaims = claimManager.listIdentifierClaims().toSet()
        val applicableUpdates = updates.filter {
            it.claim !in identifierClaims &&
                it.claim.belongsToAudience(audienceId) &&
                canBeWritten(it.claim)
        }
        val collectedClaims = collectedClaimManager.applyUpdates(user, applicableUpdates)
        return collectedClaims.filter {
            it.claim.belongsToAudience(audienceId) && canBeRead(it.claim)
        }
    }
}
