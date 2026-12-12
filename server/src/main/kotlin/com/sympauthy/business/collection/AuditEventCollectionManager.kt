package com.sympauthy.business.collection

import com.sympauthy.business.audit.AuditActivity
import com.sympauthy.business.audit.AuditCause
import com.sympauthy.business.audit.AuditStatus
import com.sympauthy.business.audit.AuditSubject
import com.sympauthy.business.audit.RecordedAuditEvent
import com.sympauthy.business.audit.RecordedAuditEventMapper
import com.sympauthy.business.claim.ClaimManager
import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.client.CLIENT_FIELD_KEY
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.client.ClientReference
import com.sympauthy.business.collection.CollectionFieldType.DATE_TIME
import com.sympauthy.business.collection.CollectionFieldType.ENUM
import com.sympauthy.business.collection.CollectionFieldType.STRING
import com.sympauthy.business.collection.CollectionOperator.EQ
import com.sympauthy.business.collection.CollectionOperator.GT
import com.sympauthy.business.collection.CollectionOperator.GTE
import com.sympauthy.business.collection.CollectionOperator.IN
import com.sympauthy.business.collection.CollectionOperator.LT
import com.sympauthy.business.collection.CollectionOperator.LTE
import com.sympauthy.business.collection.CollectionOperator.NE
import com.sympauthy.business.user.UserWithIdentifierClaims
import com.sympauthy.config.audit.AuditConfig
import com.sympauthy.config.audit.orThrow
import com.sympauthy.data.audit.AuditEventComparison
import com.sympauthy.data.audit.AuditEventCondition
import com.sympauthy.data.audit.AuditEventCriteria
import com.sympauthy.data.audit.AuditEventRepository
import com.sympauthy.data.audit.AuditEventSearch
import com.sympauthy.data.audit.findPage
import com.sympauthy.platform.wireName
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.time.LocalDateTime
import java.util.*
import com.sympauthy.business.collection.CollectionFieldType.UUID as UUID_FIELD

/**
 * Reads the security events the record still holds, for an administrator asking which accounts were tried, from
 * where, and who changed what — see `docs/design/audit.md`.
 *
 * **Its criteria reach the database**, unlike every other admin collection's: the record is the one table written
 * on every refused guess and kept for `audit.retention`, so reading all of it to answer a page would cost what the
 * record holds rather than what the page shows. The page, the filters, the free text, the order and the total are
 * one query, run over the columns the record copies out of each event; only the events of the page are read whole,
 * with the persons and the clients they name.
 *
 * **A field over a closed set is answered here**, by the values its criteria leave of the set, so a criterion naming
 * no value at all answers an empty page without a query.
 */
@Singleton
class AuditEventCollectionManager(
    @Inject private val auditEventRepository: AuditEventRepository,
    @Inject private val recordedAuditEventMapper: RecordedAuditEventMapper,
    @Inject private val collectedClaimManager: CollectedClaimManager,
    @Inject private val claimManager: ClaimManager,
    @Inject private val clientManager: ClientManager,
    @Inject private val uncheckedAuditConfig: AuditConfig
) {

    /**
     * What this collection accepts, which is what it publishes about itself.
     *
     * **It declares its fields without binding them to a row**, because its criteria reach the database. `client`
     * offers every client the configuration declares and each one an event still held names, whichever of the
     * three an event names it as.
     *
     * **Each identifier claim is a field `q` matches and no criterion names**, so an account's events are found by
     * typing its address. The collection's own fields and the grammar's parameters take precedence over a claim of
     * the same name, which is then left out rather than published as a field answering about something else.
     */
    suspend fun capabilities(): CollectionCapabilities {
        val time = CollectionField(
            name = TIME,
            type = DATE_TIME,
            key = "fields.audit_event_time",
            operators = DATE_TIME.operators,
            sortable = true
        )
        val identifierClaims = claimManager.listIdentifierClaims()
            .filterNot { it.id in SHADOWED_CLAIM_IDS }
            .map {
                CollectionField(
                    name = it.id,
                    type = STRING,
                    key = "claims.${it.id}",
                    operators = emptySet(),
                    searchable = true
                )
            }
        return CollectionCapabilities(
            fields = listOf(
                time,
                CollectionField(
                    name = TYPE,
                    type = ENUM,
                    key = TYPE_KEY,
                    operators = ENUM.operators,
                    values = enumFieldValues<AuditActivity>(TYPE_KEY)
                ),
                CollectionField(
                    name = STATUS,
                    type = ENUM,
                    key = STATUS_KEY,
                    operators = ENUM.operators,
                    values = enumFieldValues<AuditStatus>(STATUS_KEY)
                ),
                CollectionField(
                    name = USER,
                    type = UUID_FIELD,
                    key = "fields.user_id",
                    operators = UUID_FIELD.operators
                ),
                CollectionField(
                    name = CLIENT,
                    type = ENUM,
                    key = CLIENT_FIELD_KEY,
                    operators = ENUM.operators,
                    values = clientManager.getClientFieldValues(auditEventRepository.findDistinctClientIds()),
                    searchable = true
                ),
                CollectionField(
                    name = ADDRESS,
                    type = STRING,
                    key = "fields.ip",
                    operators = emptySet(),
                    searchable = true
                ),
                CollectionField(
                    name = ID,
                    type = UUID_FIELD,
                    key = "fields.audit_event_id",
                    operators = emptySet(),
                    searchable = true
                )
            ) + identifierClaims,
            defaultSort = listOf(CollectionSortKey(time, descending = false)),
            time = CollectionTime(time, uncheckedAuditConfig.orThrow().retention)
        )
    }

    /**
     * Read the page [pageParams] names of the events [criteria] keep, ordered by the moment each was written, each
     * with the persons and the clients it names.
     *
     * `user` matches the account an event is about, never an administrator who acted. `client` reads the client an
     * event is about, the one that acted and the one it concerns, and is satisfied where any of them is. `q` matches
     * the identifier claims of the account an event is about as they are now, the clients it names, its address and
     * its id.
     */
    suspend fun listEvents(
        criteria: CollectionCriteria,
        pageParams: PageParams
    ): Page<AuditEventWithReferences> {
        val activities = valuesLeftOf(criteria, TYPE, AuditActivity.entries)
        val statuses = valuesLeftOf(criteria, STATUS, AuditStatus.entries)
        if (activities?.isEmpty() == true || statuses?.isEmpty() == true) {
            return Page(items = emptyList(), page = pageParams.page, size = pageParams.size, total = 0)
        }
        val search = criteria.query?.takeIf(String::isNotBlank)?.let {
            AuditEventSearch(text = it, aboutUserIds = collectedClaimManager.listUserIdsByIdentifierContaining(it))
        }
        val entities = auditEventRepository.findPage(
            criteria = AuditEventCriteria(
                activities = activities?.mapTo(mutableSetOf(), AuditActivity::name),
                failed = statuses?.singleOrNull()?.let { it == AuditStatus.FAILURE },
                creationDates = conditionsOf<LocalDateTime>(criteria, TIME),
                aboutUserIds = conditionsOf<UUID>(criteria, USER),
                clientIds = conditionsOf<String>(criteria, CLIENT),
                search = search
            ),
            newestFirst = criteria.sort.firstOrNull()?.descending ?: false,
            page = pageParams.page,
            size = pageParams.size
        )
        val events = entities.content.map(recordedAuditEventMapper::toRecordedAuditEvent)
        val users = collectedClaimManager.listUsersWithIdentifierClaims(
            events.flatMap { listOfNotNull(it.aboutUserId, it.actor?.userIdOrNull) }.distinct()
        )
        val clients = clientManager.getClientReferences(
            events.flatMap { listOfNotNull(it.aboutClientId, it.actor?.clientIdOrNull, it.clientId) }.distinct()
        )
        return Page(
            items = events.map { event ->
                AuditEventWithReferences(
                    event = event,
                    aboutUser = event.aboutUserId?.let(users::get),
                    aboutClient = event.aboutClientId?.let(clients::get),
                    actorUser = event.actor?.userIdOrNull?.let(users::get),
                    actorClient = event.actor?.clientIdOrNull?.let(clients::get),
                    client = event.clientId?.let(clients::get)
                )
            },
            page = pageParams.page,
            size = pageParams.size,
            total = entities.totalSize.toInt()
        )
    }

    /**
     * The values of [all] the criteria on the closed set [field] leave, or null where none names it.
     */
    private fun <E : Enum<E>> valuesLeftOf(criteria: CollectionCriteria, field: String, all: List<E>): Set<E>? {
        val criteriaOnField = criteria.filters.filter { it.field.name == field }
        if (criteriaOnField.isEmpty()) return null
        return criteriaOnField.fold(all.toSet()) { left, criterion ->
            val named = all.filter { it.wireName in criterion.values }.toSet()
            when (criterion.operator) {
                EQ, IN -> left intersect named
                NE -> left - named
                else -> error("The field $field does not admit ${criterion.operator}.")
            }
        }
    }

    /**
     * The criteria on the open field [field], each as the condition it asks of the column, with every value
     * already read as [T] by the field's type.
     */
    private inline fun <reified T : Comparable<T>> conditionsOf(
        criteria: CollectionCriteria,
        field: String
    ): List<AuditEventCondition<T>> = criteria.filters
        .filter { it.field.name == field }
        .map { criterion ->
            val values = criterion.values.map { it as T }
            when (criterion.operator) {
                EQ, IN -> AuditEventCondition.OneOf(values)
                NE -> AuditEventCondition.NoneOf(values.first())
                LT -> AuditEventCondition.Compared(AuditEventComparison.LT, values.first())
                LTE -> AuditEventCondition.Compared(AuditEventComparison.LTE, values.first())
                GT -> AuditEventCondition.Compared(AuditEventComparison.GT, values.first())
                GTE -> AuditEventCondition.Compared(AuditEventComparison.GTE, values.first())
                else -> error("The field $field does not admit ${criterion.operator}.")
            }
        }

    private val RecordedAuditEvent.aboutUserId: UUID?
        get() = (about as? AuditSubject.User)?.userId

    private val RecordedAuditEvent.aboutClientId: String?
        get() = (about as? AuditSubject.Client)?.clientId

    private val AuditCause.userIdOrNull: UUID?
        get() = when (this) {
            is AuditCause.Person -> userId
            is AuditCause.PersonThroughClient -> userId
            is AuditCause.Administrator -> userId
            is AuditCause.Client, AuditCause.Server -> null
        }

    private val AuditCause.clientIdOrNull: String?
        get() = when (this) {
            is AuditCause.PersonThroughClient -> clientId
            is AuditCause.Client -> clientId
            is AuditCause.Person, is AuditCause.Administrator, AuditCause.Server -> null
        }

    private companion object {
        const val TIME = "time"
        const val TYPE = "type"
        const val STATUS = "status"
        const val USER = "user"
        const val CLIENT = "client"
        const val ADDRESS = "address"
        const val ID = "id"
        const val TYPE_KEY = "fields.audit_event_type"
        const val STATUS_KEY = "fields.audit_event_status"

        /**
         * The names an identifier claim may not take a field under: the collection's own fields, and the
         * parameters [com.sympauthy.api.collectionCriteriaOf] reads for something other than a criterion.
         */
        val SHADOWED_CLAIM_IDS = setOf(TIME, TYPE, STATUS, USER, CLIENT, ADDRESS, ID, "page", "size", "sort", "q")
    }

    /**
     * One event of the collection, with the accounts and the clients it names.
     *
     * Each account is absent where it names none or no longer exists; each client is named whether the
     * configuration still declares it or not.
     */
    data class AuditEventWithReferences(
        val event: RecordedAuditEvent,
        val aboutUser: UserWithIdentifierClaims?,
        val aboutClient: ClientReference?,
        val actorUser: UserWithIdentifierClaims?,
        val actorClient: ClientReference?,
        val client: ClientReference?
    )
}
