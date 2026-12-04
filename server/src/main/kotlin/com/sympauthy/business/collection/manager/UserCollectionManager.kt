package com.sympauthy.business.collection.manager

import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.claim.manager.GeneratedClaimsManager
import com.sympauthy.business.claim.mapper.CollectedClaimMapper
import com.sympauthy.business.claim.model.Claim
import com.sympauthy.business.claim.model.ClaimDataType
import com.sympauthy.business.claim.model.CollectedClaim
import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.collection.model.CollectionCapabilities
import com.sympauthy.business.collection.model.CollectionCriteria
import com.sympauthy.business.collection.model.CollectionFieldType
import com.sympauthy.business.collection.model.CollectionFieldType.DATE_TIME
import com.sympauthy.business.collection.model.CollectionFieldType.UUID
import com.sympauthy.business.collection.model.CollectionFieldValue
import com.sympauthy.business.collection.model.CollectionFields
import com.sympauthy.business.collection.model.Page
import com.sympauthy.business.collection.model.PageParams
import com.sympauthy.business.collection.model.collectionFields
import com.sympauthy.business.collection.model.map
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.user.mapper.UserMapper
import com.sympauthy.business.user.model.User
import com.sympauthy.business.user.model.UserStatus
import com.sympauthy.data.repository.CollectedClaimRepository
import com.sympauthy.data.repository.UserRepository
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.flow.toList
import java.time.LocalDateTime

/**
 * Manager responsible for reading the collection of users, each with their collected claims.
 *
 * Every criterion, the free text and the order are applied in memory rather than in the database.
 * This design choice is driven by the fact that claim values are stored in a separate table (collected_claims)
 * with a generic key-value structure, making SQL-based cross-claim filtering and sorting impractical — especially
 * across different database engines (H2 and PostgreSQL). This approach is consistent with the pattern used by
 * the other admin collections (ex. [ClaimCollectionManager]).
 *
 * This design should remain sustainable up to thousands of users, which is beyond the intended scale for SympAuthy.
 */
@Singleton
class UserCollectionManager(
    @Inject private val userRepository: UserRepository,
    @Inject private val collectedClaimRepository: CollectedClaimRepository,
    @Inject private val claimManager: ClaimManager,
    @Inject private val generatedClaimsManager: GeneratedClaimsManager,
    @Inject private val userMapper: UserMapper,
    @Inject private val collectedClaimMapper: CollectedClaimMapper
) {

    /**
     * What this collection accepts, which is what it publishes about itself.
     */
    suspend fun capabilities(): CollectionCapabilities = fields().capabilities

    /**
     * Read the page [pageParams] names of the users [criteria] keep, each with their claims.
     */
    suspend fun listUsers(
        criteria: CollectionCriteria,
        pageParams: PageParams
    ): Page<UserWithClaims> {
        val users = userRepository.findBySessionIdIsNull().toList().map(userMapper::toUser)
        // The one call an empty table must not make: an IN-list of nothing is not a query worth
        // sending, and everything below it answers correctly on an empty input.
        val claimEntities = if (users.isEmpty()) {
            emptyList()
        } else {
            collectedClaimRepository.findByUserIdInList(users.map(User::id))
        }
        val claimsByUserId = claimEntities
            .mapNotNull(collectedClaimMapper::toCollectedClaim)
            .groupBy(CollectedClaim::userId)
        // Read from the rows rather than from the claims they became: a row whose claim the
        // configuration no longer declares does not map, and it still dates the user's last update.
        val latestCollectionDates = claimEntities
            .groupBy { it.userId }
            .mapValues { (_, rows) -> rows.maxOf { it.collectionDate } }

        val rows = users.map { user ->
            UserRow(
                user = user,
                collectedClaims = claimsByUserId[user.id] ?: emptyList(),
                latestCollectionDate = latestCollectionDates[user.id]
            )
        }
        return fields().page(rows, criteria, pageParams).map { toUserWithClaims(it) }
    }

    /**
     * The fields this collection offers: the account's own, then one per claim this deployment
     * collects, ending on the user identifier — which is unique by construction and is therefore not
     * one a caller may order by.
     *
     * **A claim is a field named by its own identifier, typed as the claim is typed and named as the
     * claim is named.** That is what lets a console render a filter on a claim this deployment
     * configured without having been built knowing it existed.
     *
     * **A generated claim is not one of them.** Its value is computed per account, so filtering on
     * one would mean computing it for every account rather than for the page — and the free text has
     * never matched one, since nothing is collected for it.
     *
     * **Nor is a claim whose type is no field a collection offers**, which [asFieldTypeOrNull] answers:
     * a JSON document has an inside, and no criterion here reaches into one.
     *
     * **A claim named as one of the account's own fields, or as a parameter of the grammar, is left
     * out.** Either way the name is taken, and a field published under one would be a field no
     * criterion could ever reach — the document says what the collection accepts, so it may not
     * name one it would answer about something else.
     */
    private suspend fun fields(): CollectionFields<UserRow> = collectionFields(
        uniqueKey = compareBy { it.user.id }
    ) {
        field("id", UUID, key = "fields.user_id") { it.user.id }
        enumeration<UserStatus>("status", key = "fields.user_status", sortable = true) { it.user.status }
        field("created_at", DATE_TIME, sortable = true) { it.user.creationDate }
        field("last_authenticated_at", DATE_TIME, nullable = true, sortable = true) {
            it.user.lastAuthenticationDate
        }
        field("last_refreshed_at", DATE_TIME, nullable = true, sortable = true) { it.user.lastRefreshDate }

        claimManager.listEnabledClaims()
            .filterNot(Claim::generated)
            .filterNot { it.id in SHADOWED_CLAIM_IDS }
            .forEach { claim ->
                val type = claim.dataType.asFieldTypeOrNull ?: return@forEach
                field(
                    name = claim.id,
                    type = type,
                    key = "claims.${claim.id}",
                    values = claim.allowedFieldValues,
                    nullable = true,
                    sortable = true,
                    searchable = true
                ) { row ->
                    row.collectedClaims.firstOrNull { it.claim.id == claim.id }?.value
                }
            }
        defaultSort("created_at")
    }

    /**
     * The row [row] is published as, carrying the claim values this server generates for
     * that user.
     *
     * This is called on the users of one page rather than on everything the criteria kept: a user
     * the order left off the page is never published, so a value computed for them is read by
     * nothing.
     */
    private suspend fun toUserWithClaims(row: UserRow) = UserWithClaims(
        user = row.user,
        collectedClaims = row.collectedClaims,
        generatedClaimValues = generatedClaimsManager.computeValues(
            user = row.user,
            latestCollectionDate = row.latestCollectionDate
        )
    )

    /**
     * List the claims a caller asked to read the values of, or null where they asked for none.
     *
     * A null [claimIds] is every enabled claim, since a caller naming none is answered with all of
     * them, and an empty [claimIds] is a caller who asked for no claim at all. Otherwise every one
     * of [claimIds] must name an enabled claim, and one that does not throws
     * `user.claims.unknown`.
     */
    suspend fun listSelectedClaims(claimIds: List<String>?): List<EnabledClaim>? = when {
        claimIds == null -> claimManager.listEnabledClaims()
        claimIds.isEmpty() -> null
        else -> validateAndResolveClaimIds(claimIds)
    }

    /**
     * Validate that the given claim IDs reference valid enabled claims.
     * Returns the list of matching [EnabledClaim] objects.
     */
    internal fun validateAndResolveClaimIds(claimIds: List<String>): List<EnabledClaim> {
        val enabledClaims = claimManager.listEnabledClaims()
        val enabledClaimMap = enabledClaims.associateBy { it.id }
        return claimIds.map { id ->
            enabledClaimMap[id] ?: throw recoverableBusinessExceptionOf(
                "user.claims.unknown",
                "description.user.claims.unknown",
                "claim" to id
            )
        }
    }

    private companion object {

        /**
         * The names a claim may not take a field under: the account's own fields, and the four
         * parameters [com.sympauthy.api.util.collectionCriteriaOf] reads for something other than a
         * criterion.
         */
        val SHADOWED_CLAIM_IDS = setOf(
            "id", "status", "created_at", "last_authenticated_at", "last_refreshed_at",
            "page", "size", "sort", "q", "claims"
        )
    }

    /**
     * A user as this collection reads them: what the criteria, the free text and the order run over.
     *
     * It carries what was read from the tables and nothing this server computes, so that a user the
     * criteria drop, or the order leaves off the page, costs no more than the read that found them.
     *
     * [latestCollectionDate] takes no part in the criteria. It is the date of the most recent claim
     * collected from the user, over every row the table holds for them, read in the pass this
     * manager already makes over those rows so that publishing the page does not query for it one
     * user at a time.
     */
    internal data class UserRow(
        val user: User,
        val collectedClaims: List<CollectedClaim>,
        val latestCollectionDate: LocalDateTime?
    )

    /**
     * A user, and every claim value a caller listing them may publish.
     *
     * The values come from two places — [collectedClaims] is what was collected from the user, and
     * [generatedClaimValues] what this server computes for them, keyed by claim identifier — and
     * they are read together so that nothing computes one claim of one row at a time.
     */
    data class UserWithClaims(
        val user: User,
        val collectedClaims: List<CollectedClaim>,
        val generatedClaimValues: Map<String, Any?>
    )
}

/**
 * The kind of value a claim of this type holds, which is what decides the operators a filter on it
 * admits and how a word a caller sent for it is read — or null where a value of this type is no field
 * a collection offers at all.
 *
 * A [ClaimDataType.JSON] document is not: ordering one has no meaning, and free text matched against
 * one matches its syntax.
 */
internal val ClaimDataType.asFieldTypeOrNull: CollectionFieldType?
    get() = when (this) {
        ClaimDataType.BOOLEAN -> CollectionFieldType.BOOLEAN
        ClaimDataType.DATE -> CollectionFieldType.DATE
        ClaimDataType.EMAIL -> CollectionFieldType.EMAIL
        ClaimDataType.LOCALE -> CollectionFieldType.LOCALE
        ClaimDataType.NUMBER -> CollectionFieldType.NUMBER
        ClaimDataType.PHONE_NUMBER -> CollectionFieldType.PHONE_NUMBER
        ClaimDataType.STRING -> CollectionFieldType.STRING
        ClaimDataType.TIMEZONE -> CollectionFieldType.TIMEZONE
        ClaimDataType.JSON -> null
    }

/**
 * The values a filter on this claim enumerates, which is the set this deployment restricted it to,
 * and null where it restricted it to none.
 */
private val Claim.allowedFieldValues: List<CollectionFieldValue>?
    get() = allowedValues?.map {
        val value = it.toString()
        CollectionFieldValue(value, "claims.$id.$value")
    }
