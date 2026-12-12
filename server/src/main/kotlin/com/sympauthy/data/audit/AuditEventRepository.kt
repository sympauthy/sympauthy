package com.sympauthy.data.audit

import com.sympauthy.data.claim.CollectedClaimEntity
import com.sympauthy.data.escapedForLike
import io.micronaut.data.annotation.Query
import io.micronaut.data.model.Page
import io.micronaut.data.model.Pageable
import io.micronaut.data.model.Sort
import io.micronaut.data.model.jpa.criteria.PersistentEntityCriteriaBuilder
import io.micronaut.data.repository.jpa.criteria.QuerySpecification
import io.micronaut.data.repository.jpa.kotlin.CoroutineJpaSpecificationExecutor
import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import jakarta.persistence.criteria.CommonAbstractCriteria
import jakarta.persistence.criteria.CriteriaBuilder
import jakarta.persistence.criteria.Expression
import jakarta.persistence.criteria.Predicate
import jakarta.persistence.criteria.Root
import jakarta.persistence.criteria.Subquery
import java.time.LocalDateTime
import java.util.*

/**
 * Repository for [AuditEventEntity], the security events the server recorded.
 *
 * The sweep claims a bounded batch rather than issuing one unbounded `DELETE`, as the security context's does: the
 * size of that statement is whatever lowering `audit.retention` makes it, and `DELETE … LIMIT` is no part of
 * PostgreSQL. [claimExpiredIds] is the claim in `docs/standards/locking-standard.md`.
 */
interface AuditEventRepository : CoroutineCrudRepository<AuditEventEntity, UUID>,
    CoroutineJpaSpecificationExecutor<AuditEventEntity> {

    /**
     * The ids of up to [limit] events recorded before [cutoff], oldest first, locked and none another transaction
     * holds: the sweep deletes them by id, and reads nothing else of them.
     */
    @Query(
        """
        SELECT id FROM audit_events
        WHERE creation_date < :cutoff
        ORDER BY creation_date
        LIMIT :limit
        FOR UPDATE SKIP LOCKED
        """
    )
    suspend fun claimExpiredIds(cutoff: LocalDateTime, limit: Int): List<UUID>

    suspend fun deleteByIdIn(ids: List<UUID>): Int

    /**
     * Every client an event still held names, in any of the columns naming one, each once.
     */
    @Query(
        """
        SELECT about_client_id FROM audit_events WHERE about_client_id IS NOT NULL
        UNION SELECT actor_client_id FROM audit_events WHERE actor_client_id IS NOT NULL
        UNION SELECT client_id FROM audit_events WHERE client_id IS NOT NULL
        """
    )
    suspend fun findDistinctClientIds(): List<String>
}

/**
 * What a caller asks of the events the record holds, every member composing with `and`.
 *
 * [activities] and [failed] are what a criterion over a closed set comes down to once its caller has read it
 * against the set: null asks nothing, and an empty set of activities keeps no event. Each condition of the other
 * members is one criterion, so a column named twice asks for an event satisfying both.
 */
data class AuditEventCriteria(
    val activities: Set<String>? = null,
    val failed: Boolean? = null,
    val creationDates: List<AuditEventCondition<LocalDateTime>> = emptyList(),
    val aboutUserIds: List<AuditEventCondition<UUID>> = emptyList(),
    /**
     * Read off the three columns naming a client — the one an event is about, the one that acted and the one
     * it concerns — and satisfied where any of them is.
     */
    val clientIds: List<AuditEventCondition<String>> = emptyList(),
    val search: AuditEventSearch? = null
)

/**
 * One criterion on a column.
 */
sealed interface AuditEventCondition<T : Comparable<T>> {

    /**
     * The column holds one of [values].
     */
    data class OneOf<T : Comparable<T>>(val values: Collection<T>) : AuditEventCondition<T>

    /**
     * The column holds no value equal to [value], which a column holding none satisfies.
     */
    data class NoneOf<T : Comparable<T>>(val value: T) : AuditEventCondition<T>

    /**
     * The column holds a value [comparison] places against [value].
     */
    data class Compared<T : Comparable<T>>(val comparison: AuditEventComparison, val value: T) :
        AuditEventCondition<T>
}

enum class AuditEventComparison { LT, LTE, GT, GTE }

/**
 * A free text matched, partially and ignoring case, against the clients an event names, its address and its id,
 * and against the claims among [identifierClaimIds] the account an event is about holds, as they are now.
 *
 * [storedFragment] is [text] as it reads inside a stored claim value, which its caller encodes as the values are.
 * A claim a session is still signing up is not matched — see `docs/design/provisional-user.md`.
 */
data class AuditEventSearch(
    val text: String,
    val identifierClaimIds: Collection<String>,
    val storedFragment: String
)

/**
 * Read the page [page] of [size] events [criteria] keep, ordered by the moment each was written, newest first
 * where [newestFirst], and then by id, with the number of events they keep in all.
 *
 * Each set of values is spelled as equalities rather than an `in`, which the criteria query does not read properly;
 * the accounts a search matches are a subquery, so their number never reaches the statement. The page and the total
 * are two statements.
 */
suspend fun AuditEventRepository.findPage(
    criteria: AuditEventCriteria,
    newestFirst: Boolean,
    page: Int,
    size: Int
): Page<AuditEventEntity> {
    val specification = QuerySpecification<AuditEventEntity> { root, query, builder ->
        predicatesOf(criteria, root, query, builder as PersistentEntityCriteriaBuilder)
            .takeIf(List<Predicate>::isNotEmpty)
            ?.let { builder.and(*it.toTypedArray()) }
    }
    val direction = if (newestFirst) Sort.Order.Direction.DESC else Sort.Order.Direction.ASC
    val sort = Sort.of(
        Sort.Order(AuditEventEntity::creationDate.name, direction, false),
        Sort.Order(AuditEventEntity::id.name)
    )
    return findAll(specification, Pageable.from(page, size, sort))
}

private fun predicatesOf(
    criteria: AuditEventCriteria,
    root: Root<AuditEventEntity>,
    query: CommonAbstractCriteria,
    builder: PersistentEntityCriteriaBuilder
): List<Predicate> = buildList {
    val id = root.get<UUID>(AuditEventEntity::id.name)
    // The primary key, so no row holds no id: what an empty set of values asks for, which an empty `or` renders as
    // a statement neither dialect parses.
    val nothing = builder.isNull(id)
    val activity = root.get<String>(AuditEventEntity::activity.name)
    val failure = root.get<String>(AuditEventEntity::failure.name)
    val creationDate = root.get<LocalDateTime>(AuditEventEntity::creationDate.name)
    val aboutUserId = root.get<UUID>(AuditEventEntity::aboutUserId.name)
    val clientColumns = listOf(
        root.get<String>(AuditEventEntity::aboutClientId.name),
        root.get<String>(AuditEventEntity::actorClientId.name),
        root.get<String>(AuditEventEntity::clientId.name)
    )

    criteria.activities?.let { activities -> add(builder.anyEqual(listOf(activity), activities, nothing)) }
    criteria.failed?.let { failed -> add(if (failed) builder.isNotNull(failure) else builder.isNull(failure)) }
    criteria.creationDates.forEach { add(builder.satisfies(listOf(creationDate), it, nothing)) }
    criteria.aboutUserIds.forEach { add(builder.satisfies(listOf(aboutUserId), it, nothing)) }
    criteria.clientIds.forEach { add(builder.satisfies(clientColumns, it, nothing)) }
    criteria.search?.let { search ->
        val pattern = builder.literal(search.text.escapedForLike())
        // The id is read as text by a concatenation, the one spelling of a cast the criteria query renders and both
        // dialects read.
        val texts = clientColumns + root.get<String>(AuditEventEntity::address.name) +
            builder.function("CONCAT", String::class.java, id, builder.literal(""))
        val matches = texts.map { builder.containsStringIgnoreCase(it, pattern) }
        val aboutMatchingAccount = search.identifierClaimIds.takeIf(Collection<String>::isNotEmpty)?.let {
            aboutUserId.`in`(query.accountsHolding(search, builder))
        }
        add(builder.or(*(matches + listOfNotNull(aboutMatchingAccount)).toTypedArray()))
    }
}

/**
 * The accounts holding one of the claims [search] names, committed, with a value holding its fragment.
 */
private fun CommonAbstractCriteria.accountsHolding(
    search: AuditEventSearch,
    builder: PersistentEntityCriteriaBuilder
): Subquery<UUID> {
    val accounts = subquery(UUID::class.java)
    val claims = accounts.from(CollectedClaimEntity::class.java)
    val claim = claims.get<String>(CollectedClaimEntity::claim.name)
    return accounts.select(claims.get(CollectedClaimEntity::userId.name)).where(
        builder.isNull(claims.get<UUID>(CollectedClaimEntity::sessionId.name)),
        builder.or(*search.identifierClaimIds.map { builder.equal(claim, it) }.toTypedArray()),
        builder.containsStringIgnoreCase(
            claims.get(CollectedClaimEntity::value.name),
            builder.literal(search.storedFragment.escapedForLike())
        )
    )
}

/**
 * Whether one of [columns] satisfies [condition]: holds one of its values, or compares as it asks; or, for
 * [AuditEventCondition.NoneOf], whether none of them holds its value, a null column holding none. [nothing] is a
 * predicate no row satisfies.
 */
private fun <T : Comparable<T>> CriteriaBuilder.satisfies(
    columns: List<Expression<T>>,
    condition: AuditEventCondition<T>,
    nothing: Predicate
): Predicate = when (condition) {
    is AuditEventCondition.OneOf -> anyEqual(columns, condition.values, nothing)
    is AuditEventCondition.NoneOf -> and(
        *columns.map { or(isNull(it), notEqual(it, condition.value)) }.toTypedArray()
    )
    is AuditEventCondition.Compared -> or(
        *columns.map {
            when (condition.comparison) {
                AuditEventComparison.LT -> lessThan(it, condition.value)
                AuditEventComparison.LTE -> lessThanOrEqualTo(it, condition.value)
                AuditEventComparison.GT -> greaterThan(it, condition.value)
                AuditEventComparison.GTE -> greaterThanOrEqualTo(it, condition.value)
            }
        }.toTypedArray()
    )
}

/**
 * Whether one of [columns] holds one of [values], or [nothing] where there is no value.
 */
private fun <T> CriteriaBuilder.anyEqual(
    columns: List<Expression<T>>,
    values: Collection<T>,
    nothing: Predicate
): Predicate =
    if (values.isEmpty()) {
        nothing
    } else {
        or(*columns.flatMap { column -> values.map { equal(column, it) } }.toTypedArray())
    }
