package com.sympauthy.business.claim

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.user.User
import com.sympauthy.data.claim.CollectedClaimRepository
import jakarta.inject.Singleton
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.*

/**
 * Computes values for generated claims — claims whose values are produced by the authorization server
 * at runtime rather than collected from users (e.g. `sub`, `updated_at`).
 *
 * It answers for an account, so it reads the generated claims that have a value for one. A generated
 * claim belonging to a single authorization is left out: see
 * [GeneratedOpenIdConnectClaim.computedPerAccount].
 */
@Singleton
class GeneratedClaimsManager(
    private val claimManager: ClaimManager,
    private val collectedClaimRepository: CollectedClaimRepository
) {

    /**
     * Compute values for all enabled generated claims for the given [user], across every audience: `updated_at`
     * is dated by every claim collected from that user, whichever audience it is restricted to.
     */
    suspend fun computeValues(user: User): Map<String, Any?> = computeValues(user.id, { true }) {
        collectedClaimRepository.findMaxCollectionDateByUserId(user.id)?.epochSecond
    }

    /**
     * Compute values for the enabled generated claims of the [user] that a client of the [audience] may read
     * through [doors]: those whose client read door is open, which is the door every claim a client reads is
     * asked of. `updated_at` is the [audience]'s, as [computeUpdatedAt] says.
     */
    suspend fun computeValuesReadableByClient(
        user: User,
        audience: Audience,
        doors: ClaimAclTokenDoors
    ): Map<String, Any?> =
        computeValues(user.id, doors::canBeReadByClient) { computeUpdatedAt(user.id, audience) }

    /**
     * Compute values for the enabled generated claims of the [user] that the person may read through their own
     * access token, issued for the [audience], through [doors]: those whose person read door is open.
     * `updated_at` is the [audience]'s, as [computeUpdatedAt] says.
     */
    suspend fun computeValuesReadableByPerson(
        user: User,
        audience: Audience,
        doors: ClaimAclTokenDoors
    ): Map<String, Any?> =
        computeValues(user.id, doors::canBeReadByPerson) { computeUpdatedAt(user.id, audience) }

    /**
     * Compute values for all enabled generated claims of the [user], reading `updated_at`
     * from the date the caller already holds instead of querying for it.
     *
     * [latestCollectionDate] is the date of the most recent claim collected from that user, over
     * every row the table holds for them. A date read from a subset — the claims of one page, or
     * only the rows whose claim is still configured — answers with a date that is too old, and one
     * this server publishes elsewhere from the full table would then disagree with it.
     */
    suspend fun computeValues(user: User, latestCollectionDate: LocalDateTime?): Map<String, Any?> =
        computeValues(user.id, { true }) { latestCollectionDate?.epochSecond }

    private suspend fun computeValues(
        userId: UUID,
        readable: (EnabledClaim) -> Boolean,
        updatedAt: suspend () -> Long?
    ): Map<String, Any?> {
        // A generated claim this server computes per authorization rather than per account — `auth_time`
        // — has no value to answer here, and answering null for it would publish it against everybody.
        val generatedClaims = claimManager.listEnabledClaims()
            .filter { it.id in GeneratedOpenIdConnectClaim.idsComputedPerAccount && readable(it) }
        return generatedClaims.associate { claim ->
            claim.id to when (claim.id) {
                OpenIdConnectClaimId.SUB -> computeSubject(userId)
                OpenIdConnectClaimId.UPDATED_AT -> updatedAt()
                else -> null
            }
        }
    }

    /**
     * Compute the value of the `sub` claim for the given user.
     */
    fun computeSubject(userId: UUID): String = userId.toString()

    /**
     * Compute the value of the `updated_at` claim for the user [userId], as answered to the [audience].
     * Returns the timestamp (as Unix epoch seconds) of the most recent collection of a claim the [audience] has,
     * or null if none has been collected.
     *
     * Only the claims the [audience] has date it: a claim restricted to another audience leaves this server
     * only to that one, as `docs/design/claims.md` says, and so does the time it was written. A row whose
     * claim the configuration no longer enables is left out too, since no audience is answered its value.
     *
     * It takes an identifier rather than a user: `/userinfo` is a protocol endpoint, which answers from the
     * validated token without resolving the account it names.
     */
    suspend fun computeUpdatedAt(userId: UUID, audience: Audience): Long? {
        val claimIds = claimManager.listEnabledClaims()
            .filter { it.belongsToAudience(audience.id) }
            .map(Claim::id)
        return collectedClaimRepository.findMaxCollectionDateByUserIdAndClaimInList(userId, claimIds)?.epochSecond
    }

    private val LocalDateTime.epochSecond: Long get() = toInstant(ZoneOffset.UTC).epochSecond
}
