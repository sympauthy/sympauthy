package com.sympauthy.data.consent

import io.micronaut.data.annotation.Query
import io.micronaut.data.annotation.TypeDef
import io.micronaut.data.model.DataType
import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import java.time.LocalDateTime
import java.util.*

/**
 * A consent with no client is the one an audience's first-party clients share, and one with a client is that
 * third-party client's own. The pages over the consents a client acts under are spelled once for each, with
 * `client_id IS NULL` or `client_id = :clientId`, so the index over the audience, the client and the order serves both
 * the filter and the order: `IS NOT DISTINCT FROM` is no condition an index is searched with.
 *
 * The page is spelled twice — once unfiltered, once probing a provider link — rather than once
 * with a nullable provider id, because the unfiltered page has to admit users with no provider link at
 * all and no wildcard inside the `EXISTS` can express that.
 *
 * Its optional subject is a `COALESCE` rather than an `IS NULL` disjunction, for the reason above. `subject` is
 * `NOT NULL`, so an absent one degenerates to a comparison of the column with itself and matches every link to the
 * provider.
 */
interface ConsentRepository : CoroutineCrudRepository<ConsentEntity, UUID> {

    suspend fun findByUserIdAndAudienceIdAndClientIdIsNullAndRevokedAtIsNull(
        userId: UUID,
        audienceId: String
    ): ConsentEntity?

    suspend fun findByUserIdAndAudienceIdAndClientIdAndRevokedAtIsNull(
        userId: UUID,
        audienceId: String,
        clientId: String
    ): ConsentEntity?

    suspend fun findByIdAndRevokedAtIsNull(id: UUID): ConsentEntity?

    suspend fun findByIdAndUserIdAndRevokedAtIsNull(id: UUID, userId: UUID): ConsentEntity?

    suspend fun findByUserIdAndRevokedAtIsNull(userId: UUID): List<ConsentEntity>

    suspend fun findByAudienceIdAndClientIdIsNullAndRevokedAtIsNull(audienceId: String): List<ConsentEntity>

    @Query(
        """
        SELECT * FROM consents
        WHERE audience_id = :audienceId AND client_id IS NULL AND revoked_at IS NULL
        ORDER BY consented_at, id
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun findActiveByAudienceIdAndClientIdIsNull(
        audienceId: String,
        limit: Int,
        offset: Int
    ): List<ConsentEntity>

    @Query(
        """
        SELECT COUNT(*) FROM consents
        WHERE audience_id = :audienceId AND client_id IS NULL AND revoked_at IS NULL
        """
    )
    suspend fun countActiveByAudienceIdAndClientIdIsNull(audienceId: String): Long

    @Query(
        """
        SELECT * FROM consents c
        WHERE c.audience_id = :audienceId AND c.client_id IS NULL AND c.revoked_at IS NULL
          AND EXISTS (
            SELECT 1 FROM provider_user_info p
            WHERE p.user_id = c.user_id
              AND p.provider_id = :providerId
              AND p.subject = COALESCE(:subject, p.subject)
          )
        ORDER BY c.consented_at, c.id
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun findActiveByAudienceIdAndClientIdIsNullAndProvider(
        audienceId: String,
        providerId: String,
        subject: String?,
        limit: Int,
        offset: Int
    ): List<ConsentEntity>

    @Query(
        """
        SELECT COUNT(*) FROM consents c
        WHERE c.audience_id = :audienceId AND c.client_id IS NULL AND c.revoked_at IS NULL
          AND EXISTS (
            SELECT 1 FROM provider_user_info p
            WHERE p.user_id = c.user_id
              AND p.provider_id = :providerId
              AND p.subject = COALESCE(:subject, p.subject)
          )
        """
    )
    suspend fun countActiveByAudienceIdAndClientIdIsNullAndProvider(
        audienceId: String,
        providerId: String,
        subject: String?
    ): Long

    @Query(
        """
        SELECT * FROM consents
        WHERE audience_id = :audienceId AND client_id = :clientId AND revoked_at IS NULL
        ORDER BY consented_at, id
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun findActiveByAudienceIdAndClientId(
        audienceId: String,
        clientId: String,
        limit: Int,
        offset: Int
    ): List<ConsentEntity>

    @Query(
        """
        SELECT COUNT(*) FROM consents
        WHERE audience_id = :audienceId AND client_id = :clientId AND revoked_at IS NULL
        """
    )
    suspend fun countActiveByAudienceIdAndClientId(audienceId: String, clientId: String): Long

    @Query(
        """
        SELECT * FROM consents c
        WHERE c.audience_id = :audienceId AND c.client_id = :clientId AND c.revoked_at IS NULL
          AND EXISTS (
            SELECT 1 FROM provider_user_info p
            WHERE p.user_id = c.user_id
              AND p.provider_id = :providerId
              AND p.subject = COALESCE(:subject, p.subject)
          )
        ORDER BY c.consented_at, c.id
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun findActiveByAudienceIdAndClientIdAndProvider(
        audienceId: String,
        clientId: String,
        providerId: String,
        subject: String?,
        limit: Int,
        offset: Int
    ): List<ConsentEntity>

    @Query(
        """
        SELECT COUNT(*) FROM consents c
        WHERE c.audience_id = :audienceId AND c.client_id = :clientId AND c.revoked_at IS NULL
          AND EXISTS (
            SELECT 1 FROM provider_user_info p
            WHERE p.user_id = c.user_id
              AND p.provider_id = :providerId
              AND p.subject = COALESCE(:subject, p.subject)
          )
        """
    )
    suspend fun countActiveByAudienceIdAndClientIdAndProvider(
        audienceId: String,
        clientId: String,
        providerId: String,
        subject: String?
    ): Long

    /**
     * The identifiers of the clients that prompted the active consents, each once.
     */
    @Query("SELECT DISTINCT prompted_by_client_id FROM consents WHERE revoked_at IS NULL")
    suspend fun findDistinctPromptedByClientIdsOfActive(): List<String>

    /**
     * Replace the scopes of the consent [id] **iff it is still active**, with the client that prompted the change and
     * when, and answer 1 when it was and 0 when it had been revoked.
     *
     * Conditional for the reason [updateRevokedAt] is: a consent revoked since its writer read it keeps its revocation
     * rather than being handed the scopes of an authorization that came after it.
     */
    @Query(
        """
        UPDATE consents
        SET scopes = :scopes, user_consented_scopes = :userConsentedScopes,
            prompted_by_client_id = :promptedByClientId, updated_at = :updatedAt
        WHERE id = :id AND revoked_at IS NULL
        """
    )
    suspend fun updateScopes(
        id: UUID,
        @TypeDef(type = DataType.STRING_ARRAY) scopes: Array<String>,
        @TypeDef(type = DataType.STRING_ARRAY) userConsentedScopes: Array<String>,
        promptedByClientId: String,
        updatedAt: LocalDateTime
    ): Int

    /**
     * Revoke the consent [id] **iff it is still active**, and answer 1 when it was and 0 when it had already
     * been revoked.
     *
     * A compare-and-swap rather than a write by identifier alone, because every caller reads the consent active
     * before writing it and nothing holds that read until the write: a second revocation landing after the first
     * would otherwise replace who revoked the consent, and when, with its own, and the row is the only record
     * of either.
     */
    @Query(
        """
        UPDATE consents
        SET revoked_at = :revokedAt, revoked_by = :revokedBy, revoked_by_id = :revokedById
        WHERE id = :id AND revoked_at IS NULL
        """
    )
    suspend fun updateRevokedAt(
        id: UUID,
        revokedAt: LocalDateTime,
        revokedBy: String,
        revokedById: UUID
    ): Int
}
