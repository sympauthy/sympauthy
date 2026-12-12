package com.sympauthy.data.claim

import com.sympauthy.data.escapedForLike
import io.micronaut.data.annotation.Query
import io.micronaut.data.model.jpa.criteria.PersistentEntityCriteriaBuilder
import io.micronaut.data.repository.jpa.criteria.PredicateSpecification
import io.micronaut.data.repository.jpa.kotlin.CoroutineJpaSpecificationExecutor
import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import io.micronaut.data.runtime.criteria.get
import io.micronaut.data.runtime.criteria.where
import kotlinx.coroutines.flow.toList
import java.time.LocalDateTime
import java.util.*

interface CollectedClaimRepository : CoroutineCrudRepository<CollectedClaimEntity, UUID>,
    CoroutineJpaSpecificationExecutor<CollectedClaimEntity> {

    suspend fun findByUserId(userId: UUID): List<CollectedClaimEntity>

    suspend fun findByUserIdAndClaimInList(userId: UUID, claim: List<String>): List<CollectedClaimEntity>

    suspend fun findByUserIdInList(userId: List<UUID>): List<CollectedClaimEntity>

    suspend fun findByUserIdInListAndClaimInList(userId: List<UUID>, claim: List<String>): List<CollectedClaimEntity>

    @Query("SELECT MAX(c.collection_date) FROM collected_claims c WHERE c.user_id = :userId")
    suspend fun findMaxCollectionDateByUserId(userId: UUID): LocalDateTime?

    /**
     * Set verified on a collected [claim] for a given user (identified by [userId]) where it still holds [value],
     * date the verification [verificationDate], and answer how many rows that verified. If the verified is already
     * at true, the verification date will not be updated to keep the original date.
     *
     * [value] is compared as stored, so a row written since the caller read it is left alone by the statement
     * itself rather than by a read made before it. Each dialect spells the statement for itself: H2 reserves
     * `value` and reads the column only in the backticks its migration declares it in, which PostgreSQL refuses.
     */
    suspend fun updateClaimsToVerified(
        userId: UUID,
        claim: String,
        value: String,
        verificationDate: LocalDateTime
    ): Int

    /**
     * Promote every claim the account [userId] owns and the interactive flow session
     * [sessionId] collected, making them permanent, and answer how many there were.
     */
    @Query("UPDATE collected_claims SET session_id = NULL WHERE user_id = :userId AND session_id = :sessionId")
    suspend fun clearSessionId(userId: UUID, sessionId: UUID): Int

    /**
     * Collect the claims the accounts [userId] still hold provisionally, and answer how many there
     * were. Provisionality is re-asserted here rather than trusted from the read that selected them.
     */
    suspend fun deleteByUserIdInAndSessionIdIsNotNull(userId: List<UUID>): Int
}

/**
 * Find the committed claims whose claim and [CollectedClaimEntity.foldedEqualityHash] are one of
 * [claimHashes], or nothing where it is empty.
 *
 * **These are candidates, not matches**: a caller acts on a row only after re-checking the folded value
 * itself, as `docs/design/identifier-claims.md` says. A claim a session is still signing up is excluded,
 * as for every lookup by identifier — see `docs/design/provisional-user.md`.
 */
suspend fun CollectedClaimRepository.findCommittedClaimsMatching(
    claimHashes: Collection<Pair<String, Long>>
): List<CollectedClaimEntity> {
    if (claimHashes.isEmpty()) {
        return emptyList()
    }
    // Do not understand but the 'in' does not seem to work properly.
    val criteria = where<CollectedClaimEntity> {
        and {
            root[CollectedClaimEntity::sessionId].equalsNull()
            or {
                claimHashes.forEach { (claimId, hash) ->
                    and {
                        root[CollectedClaimEntity::claim] eq claimId
                        root[CollectedClaimEntity::foldedEqualityHash] eq hash
                    }
                }
            }
        }
    }
    return findAll(PredicateSpecification.where(criteria)).toList()
}

/**
 * Find the committed claims among [claimIds] whose value holds [text], ignoring case, or nothing where [claimIds] is
 * empty. A claim a session is still signing up is excluded — see `docs/design/provisional-user.md`.
 */
suspend fun CollectedClaimRepository.findCommittedClaimsContaining(
    claimIds: Collection<String>,
    text: String
): List<CollectedClaimEntity> {
    if (claimIds.isEmpty()) {
        return emptyList()
    }
    val specification = PredicateSpecification<CollectedClaimEntity> { root, builder ->
        val claim = root.get<String>(CollectedClaimEntity::claim.name)
        builder.and(
            builder.isNull(root.get<UUID>(CollectedClaimEntity::sessionId.name)),
            builder.or(*claimIds.map { builder.equal(claim, it) }.toTypedArray()),
            (builder as PersistentEntityCriteriaBuilder).containsStringIgnoreCase(
                root.get(CollectedClaimEntity::value.name),
                builder.literal(text.escapedForLike())
            )
        )
    }
    return findAll(specification).toList()
}
