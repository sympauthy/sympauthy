package com.sympauthy.data.grant

import io.micronaut.data.annotation.Query
import io.micronaut.data.repository.jpa.criteria.PredicateSpecification
import io.micronaut.data.repository.jpa.kotlin.CoroutineJpaSpecificationExecutor
import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import io.micronaut.data.runtime.criteria.get
import io.micronaut.data.runtime.criteria.where
import kotlinx.coroutines.flow.toList
import java.time.LocalDateTime
import java.util.*

/**
 * The condition every revocation adds to the grants it selects: a grant still live at the `revokedAt` it is
 * given. That is one not revoked yet, not past its own expiration date, and holding either a token not
 * expired or an authorization code not exchanged and not expired — a grant whose code is still to be
 * exchanged is one a client is about to be issued tokens under.
 *
 * It is written once so that every revocation judges the same grants live. Why a revocation reaches only
 * those is `docs/design/grants.md`.
 */
private const val LIVE_AT_REVOKED_AT = """
          AND revoked_at IS NULL AND (expiration_date IS NULL OR expiration_date >= :revokedAt)
          AND (
            EXISTS (
              SELECT 1 FROM authentication_tokens t
              WHERE t.grant_id = grants.id AND (t.expiration_date IS NULL OR t.expiration_date >= :revokedAt)
            )
            OR EXISTS (
              SELECT 1 FROM authorization_codes c
              WHERE c.grant_id = grants.id AND c.exchange_date IS NULL AND c.expiration_date >= :revokedAt
            )
          )
"""

/**
 * Every revocation reaches only a grant still live, as [LIVE_AT_REVOKED_AT] says.
 *
 * They are raw queries because the derived form can neither group an expiry, which a token without an
 * expiration date passes, nor reach the tokens and the codes of a grant.
 */
interface GrantRepository : CoroutineCrudRepository<GrantEntity, UUID>, CoroutineJpaSpecificationExecutor<GrantEntity> {

    /**
     * The identifiers of every grant a revocation written at [revokedAt] would reach, which is what being live
     * means.
     *
     * It reads the same condition the revocations below select by, so a grant read as live here is one a
     * revocation at that moment takes out of service, and one read otherwise is one it would leave as it is.
     */
    @Query(
        """
        SELECT id FROM grants
        WHERE TRUE
          $LIVE_AT_REVOKED_AT
        """
    )
    suspend fun findLiveIdsAt(revokedAt: LocalDateTime): List<UUID>

    /**
     * The grant [id] where a revocation written at [revokedAt] would reach it, and null where it would not or
     * there is no such grant.
     */
    @Query(
        """
        SELECT * FROM grants
        WHERE id = :id
          $LIVE_AT_REVOKED_AT
        """
    )
    suspend fun findLiveByIdAt(id: UUID, revokedAt: LocalDateTime): GrantEntity?

    /**
     * The identifiers of the grants among [ids] that a revocation written at [revokedAt] would reach.
     */
    @Query(
        """
        SELECT id FROM grants
        WHERE id IN (:ids)
          $LIVE_AT_REVOKED_AT
        """
    )
    suspend fun findLiveIdsByIdInAt(ids: Collection<UUID>, revokedAt: LocalDateTime): List<UUID>

    /**
     * The identifiers of the grants a token exchange (RFC 8693) opened from a token of one of the grants
     * identified by [actorGrantIds], that a revocation written at [revokedAt] would reach.
     */
    @Query(
        """
        SELECT id FROM grants
        WHERE actor_grant_id IN (:actorGrantIds)
          $LIVE_AT_REVOKED_AT
        """
    )
    suspend fun findLiveIdsByActorGrantIdInAt(actorGrantIds: Collection<UUID>, revokedAt: LocalDateTime): List<UUID>

    /**
     * The identifiers of the grants opened by proving one of the passwords identified by [passwordIds], that a
     * revocation written at [revokedAt] would reach.
     */
    @Query(
        """
        SELECT id FROM grants
        WHERE password_id IN (:passwordIds)
          $LIVE_AT_REVOKED_AT
        """
    )
    suspend fun findLiveIdsByPasswordIdInAt(passwordIds: Collection<UUID>, revokedAt: LocalDateTime): List<UUID>

    /**
     * The identifiers of the grants opened by proving the passkey identified by [passkeyId], that a revocation
     * written at [revokedAt] would reach.
     */
    @Query(
        """
        SELECT id FROM grants
        WHERE passkey_id = :passkeyId
          $LIVE_AT_REVOKED_AT
        """
    )
    suspend fun findLiveIdsByPasskeyIdAt(passkeyId: UUID, revokedAt: LocalDateTime): List<UUID>

    /**
     * The identifiers of the grants of [userId] opened for the audience identified by [audienceId], except the
     * act-as grants opened for it, that a revocation written at [revokedAt] would reach.
     */
    @Query(
        """
        SELECT id FROM grants
        WHERE user_id = :userId AND audience_id = :audienceId AND actor_grant_id IS NULL
          $LIVE_AT_REVOKED_AT
        """
    )
    suspend fun findLiveIdsByUserIdAndAudienceIdAndActorGrantIdIsNullAt(
        userId: UUID,
        audienceId: String,
        revokedAt: LocalDateTime
    ): List<UUID>

    /**
     * Revoke every grant among [ids] that is still live at [revokedAt]. Returns the number of grants revoked.
     *
     * It keeps the condition the selects above read, so a grant that stopped being live since one of them read
     * it is not written a second time.
     */
    @Query(
        """
        UPDATE grants
        SET revoked_at = :revokedAt, revoked_by = :revokedBy, revoked_by_id = :revokedById
        WHERE id IN (:ids)
          $LIVE_AT_REVOKED_AT
        """
    )
    suspend fun updateRevokedAtByIdIn(
        ids: List<UUID>,
        revokedAt: LocalDateTime,
        revokedBy: String,
        revokedById: UUID?
    ): Int

    suspend fun findByIdIn(ids: Collection<UUID>): List<GrantEntity>

    /**
     * How long what was issued under each of the grants [ids] lives, read off its tokens and its authorization
     * codes.
     */
    @Query(
        """
        SELECT
          g.id AS grant_id,
          (SELECT COUNT(*) FROM authentication_tokens t WHERE t.grant_id = g.id) AS token_count,
          (SELECT MAX(t.expiration_date) FROM authentication_tokens t WHERE t.grant_id = g.id)
            AS latest_token_expiration_date,
          (SELECT COUNT(*) FROM authentication_tokens t WHERE t.grant_id = g.id AND t.expiration_date IS NULL)
            AS unexpiring_token_count,
          (SELECT MAX(c.expiration_date) FROM authorization_codes c WHERE c.grant_id = g.id)
            AS latest_code_expiration_date
        FROM grants g
        WHERE g.id IN (:ids)
        """
    )
    suspend fun findLifetimesByIdIn(ids: Collection<UUID>): List<GrantLifetimeEntity>

    /**
     * The identifiers of the clients the stored grants were opened for, each once.
     */
    @Query("SELECT DISTINCT client_id FROM grants")
    suspend fun findDistinctClientIds(): List<String>

    /**
     * The identifiers of the audiences the stored grants were opened for, each once.
     */
    @Query("SELECT DISTINCT audience_id FROM grants")
    suspend fun findDistinctAudienceIds(): List<String>

    /**
     * Delete every grant no token is left under and no authorization code names, and answer how many there
     * were. A grant is kept as long as a code names it, revoked or not, as `docs/design/grants.md` says; the
     * foreign key from `authorization_codes` refuses the delete otherwise.
     */
    @Query(
        """
        DELETE FROM grants
        WHERE NOT EXISTS (SELECT 1 FROM authentication_tokens t WHERE t.grant_id = grants.id)
          AND NOT EXISTS (SELECT 1 FROM authorization_codes c WHERE c.grant_id = grants.id)
        """
    )
    suspend fun deleteFinished(): Int
}

/**
 * Find the grants among [ids], held by one of [userIds], and opened for one of [clientIds] and one of
 * [audienceIds], each as far as it is given: a null set narrows nothing, and an empty one leaves no grant.
 *
 * At least one set is given; the grants are read whatever state they are in.
 */
suspend fun GrantRepository.findMatching(
    ids: Collection<UUID>?,
    userIds: Collection<UUID>?,
    clientIds: Collection<String>?,
    audienceIds: Collection<String>?
): List<GrantEntity> {
    val sets = listOf(ids, userIds, clientIds, audienceIds)
    require(sets.any { it != null }) { "Finding the grants matching nothing would find every grant." }
    if (sets.any { it != null && it.isEmpty() }) {
        return emptyList()
    }
    // Each set is spelled as equalities rather than an `in`, which the criteria query does not read properly.
    val criteria = where<GrantEntity> {
        and {
            ids?.let { values -> or { values.forEach { root[GrantEntity::id] eq it } } }
            userIds?.let { values -> or { values.forEach { root[GrantEntity::userId] eq it } } }
            clientIds?.let { values -> or { values.forEach { root[GrantEntity::clientId] eq it } } }
            audienceIds?.let { values -> or { values.forEach { root[GrantEntity::audienceId] eq it } } }
        }
    }
    return findAll(PredicateSpecification.where(criteria)).toList()
}
