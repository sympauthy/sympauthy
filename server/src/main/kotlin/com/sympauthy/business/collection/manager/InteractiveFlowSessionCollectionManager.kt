package com.sympauthy.business.collection.manager

import com.sympauthy.business.claim.manager.CollectedClaimManager
import com.sympauthy.business.client.manager.CLIENT_FIELD_KEY
import com.sympauthy.business.client.manager.ClientManager
import com.sympauthy.business.client.model.ClientReference
import com.sympauthy.business.collection.model.CollectionCapabilities
import com.sympauthy.business.collection.model.CollectionCriteria
import com.sympauthy.business.collection.model.CollectionFieldType.BOOLEAN
import com.sympauthy.business.collection.model.CollectionFieldType.DATE_TIME
import com.sympauthy.business.collection.model.CollectionFieldType.ENUM
import com.sympauthy.business.collection.model.CollectionFieldType.NUMBER
import com.sympauthy.business.collection.model.CollectionFieldType.STRING
import com.sympauthy.business.collection.model.CollectionFieldType.TIMEZONE
import com.sympauthy.business.collection.model.CollectionFields
import com.sympauthy.business.collection.model.Page
import com.sympauthy.business.collection.model.PageParams
import com.sympauthy.business.collection.model.collectionFields
import com.sympauthy.business.collection.model.enumFieldValues
import com.sympauthy.business.collection.model.map
import com.sympauthy.business.flow.manager.InteractiveFlowEngine
import com.sympauthy.business.flow.manager.InteractiveFlowPurposeRegistry
import com.sympauthy.business.flow.mapper.InteractiveFlowSessionMapper
import com.sympauthy.business.flow.mapper.InteractiveFlowSessionSecurityContextMapper
import com.sympauthy.business.flow.model.DebugInformation
import com.sympauthy.business.flow.model.InteractiveFlowPurpose
import com.sympauthy.business.flow.model.InteractiveFlowPurposeProgress
import com.sympauthy.business.flow.model.InteractiveFlowPurposeStatus
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowSessionSecurityContext
import com.sympauthy.business.flow.model.InteractiveFlowSessionStatus
import com.sympauthy.business.flow.model.InteractiveFlowType
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.interactiveFlowSessionExpiredExceptionOf
import com.sympauthy.business.user.model.UserWithIdentifierClaims
import com.sympauthy.data.repository.InteractiveFlowSessionRepository
import com.sympauthy.data.repository.InteractiveFlowSessionSecurityContextRepository
import com.sympauthy.platform.util.wireName
import com.sympauthy.platform.monitoring.loggerForClass
import com.sympauthy.platform.monitoring.manager.ConditionMonitor
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.toList
import java.time.LocalDateTime
import java.util.*
import com.sympauthy.business.collection.model.CollectionFieldType.UUID as UUID_FIELD

/**
 * Reads the interactive flow sessions this server currently holds, for an operator debugging one.
 *
 * **It reads the rows rather than the sealed [InteractiveFlowSession] the flow passes around**, and that is
 * what makes the status honest. [InteractiveFlowSessionMapper.toInteractiveFlowSession] puts expiry ahead of
 * cancellation and completion, so a session that completed and has since passed its expiration projects as a
 * failed one — correct for the engine, which is deciding what to do with the session now, and wrong here,
 * where somebody is asking what happened. The status is therefore
 * [InteractiveFlowSessionMapper.toStatus]'s, and where the sealed model is needed it is built for that status
 * through [InteractiveFlowSessionMapper.toInteractiveFlowSessionAs].
 *
 * **The collection is read in memory**, as every other admin collection is — see
 * [com.sympauthy.business.collection.manager.UserCollectionManager] for the reason. This set is bounded by the session
 * expiry window rather than by how long the deployment has been running, so it is smaller than the user table
 * the same approach already serves.
 *
 * **Reading it is four reads.** Every session and every place any of them was driven from, then —
 * once the order has decided which rows are published — the users of that page and their identifier claims.
 * A session the criteria kept but the page left off costs nothing beyond the rows it was read from.
 *
 * **What is published costs more, per row, and deliberately.** Answering which purpose a session is stopped
 * at is the engine's walk, and the walk asks every handler in turn — so a page of twenty costs twenty walks,
 * not one read. That is the question the endpoint exists to answer and it is not stored anywhere; keeping it
 * on the page rather than on everything the criteria kept is what bounds it.
 *
 * **It reads no attached record for the collection.** The client is a column on the session, so every criterion
 * matches against the session row and the places it was driven from — any of them, since a session that
 * moved mid-flow holds several and an operator searching for an address means whichever of them it appeared
 * in. The detail reads the attached records, one session at a time, through the handlers that own them, and
 * the places a session holds are a collection of their own rather than something the detail carries: they
 * are a trail an operator opens deliberately, and they are the one attached record with no handler.
 */
@Singleton
class InteractiveFlowSessionCollectionManager(
    @Inject private val sessionRepository: InteractiveFlowSessionRepository,
    @Inject private val securityContextRepository: InteractiveFlowSessionSecurityContextRepository,
    @Inject private val collectedClaimManager: CollectedClaimManager,
    @Inject private val sessionMapper: InteractiveFlowSessionMapper,
    @Inject private val securityContextMapper: InteractiveFlowSessionSecurityContextMapper,
    @Inject private val engine: InteractiveFlowEngine,
    @Inject private val purposeRegistry: InteractiveFlowPurposeRegistry,
    @Inject private val clientManager: ClientManager,
    @Inject private val conditionMonitor: ConditionMonitor
) {

    private val logger = loggerForClass()

    /**
     * What the session collection accepts, which is what it publishes about itself.
     */
    suspend fun capabilities(): CollectionCapabilities = sessionFields().capabilities

    /**
     * What the collection of the places one session was driven from accepts, which is what it publishes about
     * itself.
     */
    suspend fun securityContextCapabilities(): CollectionCapabilities = securityContextFields().capabilities

    /**
     * Read the page [pageParams] names of the sessions [criteria] keep.
     *
     * The order ends on the session's identifier, so it is total and a new session appends at the tail.
     */
    suspend fun listSessions(
        criteria: CollectionCriteria,
        pageParams: PageParams
    ): Page<InteractiveFlowSessionSummary> {
        val securityContexts = securityContextRepository.findAll().toList()
            .map(securityContextMapper::toInteractiveFlowSessionSecurityContext)
            .groupBy(InteractiveFlowSessionSecurityContext::sessionId)

        val entitiesById = sessionRepository.findAll().toList().associateBy(sessionMapper::toId)

        val rows = entitiesById.map { (id, entity) ->
            InteractiveFlowSessionRow(
                id = id,
                status = sessionMapper.toStatus(entity),
                flowType = sessionMapper.toFlowType(entity),
                purposes = sessionMapper.toPurposes(entity),
                initiatingClientId = entity.initiatingClientId,
                sessionDate = entity.sessionDate,
                expirationDate = entity.expirationDate,
                userId = entity.userId,
                signedUp = entity.signedUp,
                securityContexts = securityContexts[id].orEmpty()
            )
        }

        val page = sessionFields().page(rows, criteria, pageParams)
        val users = collectedClaimManager.listUsersWithIdentifierClaims(
            page.items.mapNotNull(InteractiveFlowSessionRow::userId)
        )
        val clients = clientManager.getClientReferences(
            page.items.mapNotNull(InteractiveFlowSessionRow::initiatingClientId)
        )
        // The sealed model is built for the page and not beside every row: it is read only to walk the
        // purposes of what is published, so a session the criteria kept but the order left off pays for
        // neither the mapping nor the walk — and a row that cannot be read back cannot take down a page it
        // does not appear on.
        return page.map { row ->
            val session = sessionMapper.toInteractiveFlowSessionAs(
                entitiesById.getValue(row.id),
                row.status
            )
            toSummary(row, session, users, clients)
        }
    }

    /**
     * Read the session [id], what its flow holds of its own, every purpose it carries and where each one stands,
     * or null where no session holds that identifier — which, past the expiry window, is every session this server
     * ever ran.
     *
     * The flow and each purpose are described by the handler that owns them. Nothing catches around those calls: a
     * handler that cannot describe a session is a bug to see rather than a flow or a purpose that quietly says
     * nothing.
     */
    suspend fun findSessionOrNull(id: UUID): InteractiveFlowSessionDetail? {
        val entity = sessionRepository.findById(id) ?: return null
        val status = sessionMapper.toStatus(entity)
        val session = sessionMapper.toInteractiveFlowSessionAs(entity, status)
        val completedPurposes = sessionMapper.toCompletedPurposes(entity).toSet()
        val currentPurpose = currentPurposeOrNull(session)
        // An expired session carries no error columns — nothing failed, the person stopped — so the
        // failure it ended with is the one the flow synthesises to route them, read from where that
        // one is named rather than from a row nothing wrote.
        val expired = if (status == InteractiveFlowSessionStatus.EXPIRED) {
            interactiveFlowSessionExpiredExceptionOf(entity.expirationDate)
        } else null

        return InteractiveFlowSessionDetail(
            id = session.id,
            status = status,
            flowType = session.flowType,
            initiatingClient = session.initiatingClientId?.let { clientManager.getClientReference(it) },
            flowId = session.flowId,
            user = entity.userId?.let { collectedClaimManager.findUserWithIdentifierClaimsOrNull(it) },
            signedUp = entity.signedUp,
            sessionDate = entity.sessionDate,
            expirationDate = entity.expirationDate,
            errorDetailsId = expired?.detailsId ?: entity.errorDetailsId,
            errorDescriptionId = expired?.descriptionId ?: entity.errorDescriptionId,
            errorValues = expired?.values ?: entity.errorValues,
            debugInformation = purposeRegistry.getForFlowType(session.flowType).debugInformation(session),
            purposes = session.purposes.map { purpose ->
                InteractiveFlowPurposeProgress(
                    purpose = purpose,
                    status = when {
                        purpose in completedPurposes -> InteractiveFlowPurposeStatus.COMPLETED
                        purpose == currentPurpose -> InteractiveFlowPurposeStatus.CURRENT
                        else -> InteractiveFlowPurposeStatus.PENDING
                    },
                    debugInformation = purposeRegistry.getForPurpose(purpose).debugInformation(session)
                )
            }
        )
    }

    /**
     * Read the page [pageParams] names of the places [session] was driven from.
     *
     * **Most recently seen first where the caller named no order of their own**, because what a reader
     * opens a stalled session for is where it is being driven from now. That is a column every request
     * rewrites, so two calls agree on a snapshot and a walk in progress can see a place twice or skip one;
     * the endpoint's own description says so.
     */
    suspend fun listSecurityContexts(
        session: InteractiveFlowSession,
        criteria: CollectionCriteria,
        pageParams: PageParams
    ): Page<InteractiveFlowSessionSecurityContext> {
        val places = securityContextRepository.findBySessionId(session.id)
            .map(securityContextMapper::toInteractiveFlowSessionSecurityContext)
        return securityContextFields().page(places, criteria, pageParams)
    }

    /**
     * The purpose driving [session], or null where none does — which is every terminal session, since the
     * engine's walk is over an ongoing one — and where the walk could not answer.
     *
     * A session that was ongoing when it expired is built as ongoing and does have one: which purpose it
     * stalled on is the question an operator opened it with.
     *
     * **The walk's failure is caught here, unlike a handler's refusal to describe a session.** The two look
     * alike and are not. `nextStepOrNull` answers to the engine, which drives a live flow where a missing
     * attached record, a client the configuration has dropped and a configuration that stopped parsing are
     * each a genuine failure that must stop the person — whereas this collection only asks it a question, about
     * somebody else's session, and one row the engine would refuse to advance must not take down the page
     * every other row is on. `debugInformation` was written for this endpoint and its contract is to answer,
     * so a failure there is a bug in something this surface owns and nothing catches around it.
     *
     * **Which is why what is caught is anything, rather than the failures anybody thought of.** The walk
     * reaches most of the server — every handler, the records they read, the claims and the configuration
     * behind them — and those throw out of more than one hierarchy: a `BusinessException` for a client the
     * configuration no longer declares, a `ConfigurationException` for a configuration that would not parse,
     * neither of which shares a supertype with the other. Enumerating them is how this was first written and
     * the second one was already missing. What is not caught is a cancellation, which says the request this
     * was answering for is gone, and the log is what keeps a swallowed failure from being invisible.
     */
    internal suspend fun currentPurposeOrNull(session: InteractiveFlowSession): InteractiveFlowPurpose? {
        val ongoing = session as? OnGoingInteractiveFlowSession ?: return null
        return try {
            engine.currentPurposeOrNull(ongoing)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (!conditionMonitor.absorb(failure)) {
                logger.warn(failure) { "Could not tell which purpose session ${ongoing.id} is stopped at." }
            }
            null
        }
    }

    /**
     * The fields the session collection offers, ending on the session identifier, which is unique by
     * construction — and which is therefore not one a caller may order by.
     *
     * **`ip` and `user_agent` read every place the session was driven from**, so a criterion on either is
     * satisfied by any of them: an operator searching for an address finds the session it appeared in
     * whether or not it is the latest one. **`purpose` reads every purpose the session carries** the same way, so
     * it matches a session any of whose purposes is the one asked for.
     */
    private suspend fun sessionFields(): CollectionFields<InteractiveFlowSessionRow> = collectionFields(
        uniqueKey = compareBy(InteractiveFlowSessionRow::id)
    ) {
        field("id", UUID_FIELD, key = "fields.interactive_flow_session_id") { it.id }
        enumeration<InteractiveFlowSessionStatus>(
            name = "status",
            key = "fields.interactive_flow_session_status",
            sortable = true,
            read = InteractiveFlowSessionRow::status
        )
        enumeration<InteractiveFlowType>(
            name = "flow_type",
            key = "fields.interactive_flow_type",
            sortable = true,
            read = InteractiveFlowSessionRow::flowType
        )
        field(
            name = "purpose",
            type = ENUM,
            key = "fields.interactive_flow_purpose",
            values = enumFieldValues<InteractiveFlowPurpose>("fields.interactive_flow_purpose")
        ) { row -> row.purposes.map { it.wireName } }
        enumeration(
            name = "client",
            key = CLIENT_FIELD_KEY,
            values = clientManager.getClientFieldValues(sessionRepository.findDistinctInitiatingClientIds()),
            nullable = true,
            sortable = true,
            searchable = true,
            read = InteractiveFlowSessionRow::initiatingClientId
        )
        field("user", UUID_FIELD, key = "fields.user_id", nullable = true) { it.userId }
        field("signed_up", BOOLEAN, sortable = true, read = InteractiveFlowSessionRow::signedUp)
        field("session_date", DATE_TIME, sortable = true, read = InteractiveFlowSessionRow::sessionDate)
        field(
            name = "expiration_date",
            type = DATE_TIME,
            sortable = true,
            read = InteractiveFlowSessionRow::expirationDate
        )
        field("ip", STRING, nullable = true, searchable = true) { row ->
            row.securityContexts.map(InteractiveFlowSessionSecurityContext::ip)
        }
        field("user_agent", STRING, nullable = true, searchable = true) { row ->
            row.securityContexts.mapNotNull(InteractiveFlowSessionSecurityContext::userAgent)
        }
        defaultSort("session_date")
    }

    /**
     * The fields the collection of one session's places offers, ending on the address and the user agent, which
     * are unique within a session by construction: they are what the fingerprint the places are deduplicated
     * on is computed from. Neither is therefore a key a caller may order by.
     */
    private suspend fun securityContextFields(): CollectionFields<InteractiveFlowSessionSecurityContext> =
        collectionFields(
            uniqueKey = compareBy<InteractiveFlowSessionSecurityContext> { it.ip }
                .thenBy(nullsLast()) { it.userAgent }
        ) {
            field("ip", STRING, searchable = true, read = InteractiveFlowSessionSecurityContext::ip)
            field(
                name = "user_agent",
                type = STRING,
                nullable = true,
                searchable = true,
                read = InteractiveFlowSessionSecurityContext::userAgent
            )
            field(
                name = "country_code",
                type = STRING,
                nullable = true,
                sortable = true,
                searchable = true,
                read = InteractiveFlowSessionSecurityContext::countryCode
            )
            field(
                name = "region",
                type = STRING,
                nullable = true,
                sortable = true,
                searchable = true,
                read = InteractiveFlowSessionSecurityContext::region
            )
            field(
                name = "city",
                type = STRING,
                nullable = true,
                sortable = true,
                searchable = true,
                read = InteractiveFlowSessionSecurityContext::city
            )
            field(
                name = "time_zone",
                type = TIMEZONE,
                nullable = true,
                sortable = true,
                read = InteractiveFlowSessionSecurityContext::timeZone
            )
            field(
                name = "first_seen_date",
                type = DATE_TIME,
                sortable = true,
                read = InteractiveFlowSessionSecurityContext::firstSeenDate
            )
            field(
                name = "last_seen_date",
                type = DATE_TIME,
                sortable = true,
                read = InteractiveFlowSessionSecurityContext::lastSeenDate
            )
            field(
                name = "observation_count",
                type = NUMBER,
                sortable = true,
                read = InteractiveFlowSessionSecurityContext::observationCount
            )
            field(
                name = "proven_date",
                type = DATE_TIME,
                nullable = true,
                sortable = true,
                read = InteractiveFlowSessionSecurityContext::provenDate
            )
            defaultSort("-last_seen_date")
        }

    /**
     * The row [row] is published as, with the purpose driving it, the account it belongs to and the client it was
     * started for.
     *
     * Called on the sessions of one page rather than on everything the criteria kept: the walk that answers
     * the current purpose asks every handler, so a session the order left off costs none of those reads.
     */
    private suspend fun toSummary(
        row: InteractiveFlowSessionRow,
        session: InteractiveFlowSession,
        users: Map<UUID, UserWithIdentifierClaims>,
        clients: Map<String, ClientReference>
    ) = InteractiveFlowSessionSummary(
        id = row.id,
        status = row.status,
        flowType = row.flowType,
        currentPurpose = currentPurposeOrNull(session),
        initiatingClient = row.initiatingClientId?.let(clients::getValue),
        signedUp = row.signedUp,
        user = row.userId?.let(users::get),
        securityContext = row.securityContexts.maxByOrNull(
            InteractiveFlowSessionSecurityContext::lastSeenDate
        ),
        sessionDate = row.sessionDate,
        expirationDate = row.expirationDate
    )

    /**
     * A session as this collection reads it: what the criteria, the free text and the order run over.
     *
     * Every field is read off the row rather than off the sealed model, and the model is not carried here at
     * all. Partly because the model drops some of them on some of its states — a failed session carries
     * neither its date, nor its user, nor how far it got — and those are the sessions this collection exists
     * for; and partly because nothing the criteria drop should cost anything more than the row it was read
     * from.
     */
    internal data class InteractiveFlowSessionRow(
        val id: UUID,
        val status: InteractiveFlowSessionStatus,
        val flowType: InteractiveFlowType,
        val purposes: List<InteractiveFlowPurpose>,
        val initiatingClientId: String?,
        val sessionDate: LocalDateTime,
        val expirationDate: LocalDateTime,
        val userId: UUID?,
        val signedUp: Boolean,
        val securityContexts: List<InteractiveFlowSessionSecurityContext>
    )

    /**
     * One row of the session collection.
     *
     * [user] is absent where the session has not identified anybody **and** where the account it identified
     * is one this very session is still signing up. [signedUp] is what tells those two apart, and it is why
     * it is on the row.
     *
     * [securityContext] is the place the session was last driven from, and it is absent only where nothing
     * was recorded against it at all. The rest of the trail is on the detail — see
     * [InteractiveFlowSessionSecurityContext].
     */
    data class InteractiveFlowSessionSummary(
        val id: UUID,
        val status: InteractiveFlowSessionStatus,
        val flowType: InteractiveFlowType,
        val currentPurpose: InteractiveFlowPurpose?,
        val initiatingClient: ClientReference?,
        val signedUp: Boolean,
        val user: UserWithIdentifierClaims?,
        val securityContext: InteractiveFlowSessionSecurityContext?,
        val sessionDate: LocalDateTime,
        val expirationDate: LocalDateTime
    )

    /**
     * One session, what its flow holds of its own, every purpose it carries and where each one stands.
     *
     * The three error fields are the keys the session ended with and the values they interpolate, carried
     * unrendered as `docs/standards/i18n-standard.md` has every message. A session that ran out of time ended with a
     * failure nothing wrote down, so its three are the ones
     * [com.sympauthy.business.flow.model.interactiveFlowSessionExpiredExceptionOf] names; every status but
     * that one and [InteractiveFlowSessionStatus.FAILED] carries none.
     */
    data class InteractiveFlowSessionDetail(
        val id: UUID,
        val status: InteractiveFlowSessionStatus,
        val flowType: InteractiveFlowType,
        val initiatingClient: ClientReference?,
        val flowId: String?,
        val user: UserWithIdentifierClaims?,
        val signedUp: Boolean,
        val sessionDate: LocalDateTime,
        val expirationDate: LocalDateTime,
        val errorDetailsId: String?,
        val errorDescriptionId: String?,
        val errorValues: Map<String, String>?,
        val debugInformation: List<DebugInformation>,
        val purposes: List<InteractiveFlowPurposeProgress>
    )
}
