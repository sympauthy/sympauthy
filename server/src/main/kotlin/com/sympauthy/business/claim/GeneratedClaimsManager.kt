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
    suspend fun computeValues(user: User): Map<String, Any?> =
        computeValues(user.id, claimManager.listEnabledClaims()) {
            collectedClaimRepository.findMaxCollectionDateByUserId(user.id)?.epochSecond
        }

    /**
     * Compute values for the enabled generated claims of the [user] that a client of the [audience] may read
     * through [doors]: those whose client read door is open, which is the door every claim a client reads is
     * asked of. `updated_at` is dated by the claims that client may read, as [computeUpdatedAt] says.
     */
    suspend fun computeValuesReadableByClient(
        user: User,
        audience: Audience,
        doors: ClaimAclTokenDoors
    ): Map<String, Any?> =
        computeValuesReadable(user.id) { it.belongsToAudience(audience.id) && doors.canBeReadByClient(it) }

    /**
     * Compute values for the enabled generated claims of the [user] that the person may read through their own
     * access token, issued for the [audience], through [doors]: those whose person read door is open.
     * `updated_at` is dated by the claims the person may read through it, as [computeUpdatedAt] says.
     */
    suspend fun computeValuesReadableByPerson(
        user: User,
        audience: Audience,
        doors: ClaimAclTokenDoors
    ): Map<String, Any?> = computeValuesReadable(user.id, readableByPerson(audience, doors))

    /**
     * Compute values for all enabled generated claims of the [user], reading `updated_at`
     * from the date the caller already holds instead of querying for it.
     *
     * [latestCollectionDate] is the date of the most recent claim collected from that user, over
     * every row the table holds for them, as [computeValues] reads it for one user. A date read from a
     * subset — the claims of one page, or only the rows whose claim is still configured — answers with a
     * date that is too old, and the administration API would then answer two dates for one account.
     */
    suspend fun computeValues(user: User, latestCollectionDate: LocalDateTime?): Map<String, Any?> =
        computeValues(user.id, claimManager.listEnabledClaims()) { latestCollectionDate?.epochSecond }

    /**
     * Compute the value of the `updated_at` claim for the account [userId], as the person may read it through
     * an access token issued for the [audience], through [doors]: null where the person read door of
     * `updated_at` is shut, or where no claim it dates was collected.
     *
     * It takes the account's identifier rather than the account, so a caller answering from a validated token
     * need not resolve the account the token names.
     */
    suspend fun computeUpdatedAtReadableByPerson(userId: UUID, audience: Audience, doors: ClaimAclTokenDoors): Long? {
        val readableClaims = claimManager.listEnabledClaims().filter(readableByPerson(audience, doors))
        if (readableClaims.none { it.id == OpenIdConnectClaimId.UPDATED_AT }) {
            return null
        }
        return computeUpdatedAt(userId, readableClaims)
    }

    private fun readableByPerson(audience: Audience, doors: ClaimAclTokenDoors): (EnabledClaim) -> Boolean =
        { it.belongsToAudience(audience.id) && doors.canBeReadByPerson(it) }

    private suspend fun computeValuesReadable(
        userId: UUID,
        readable: (EnabledClaim) -> Boolean
    ): Map<String, Any?> {
        val readableClaims = claimManager.listEnabledClaims().filter(readable)
        return computeValues(userId, readableClaims) { computeUpdatedAt(userId, readableClaims) }
    }

    private suspend fun computeValues(
        userId: UUID,
        claims: List<EnabledClaim>,
        updatedAt: suspend () -> Long?
    ): Map<String, Any?> {
        // A generated claim this server computes per authorization rather than per account — `auth_time`
        // — has no value to answer here, and answering null for it would publish it against everybody.
        val generatedClaims = claims.filter { it.id in GeneratedOpenIdConnectClaim.idsComputedPerAccount }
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
     * Compute the value of the `updated_at` claim for the account [userId], as answered to a reader who may read
     * [readableClaims]. Returns the timestamp (as Unix epoch seconds) of the most recent collection of one of
     * them, or null if none has been collected.
     *
     * Only what the reader may read dates it: a claim of another audience, or one whose door is shut to the
     * reader, is answered with nothing about it, and so is the time it was written — see
     * `docs/design/claims.md`. A row whose claim the configuration no longer enables is never readable.
     */
    private suspend fun computeUpdatedAt(userId: UUID, readableClaims: List<EnabledClaim>): Long? =
        collectedClaimRepository.findMaxCollectionDateByUserIdAndClaimInList(userId, readableClaims.map(Claim::id))
            ?.epochSecond

    private val LocalDateTime.epochSecond: Long get() = toInstant(ZoneOffset.UTC).epochSecond
}
