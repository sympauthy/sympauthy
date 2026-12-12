package com.sympauthy.business.audit

import com.sympauthy.business.grant.Grant
import com.sympauthy.business.grant.GrantRevokedBy
import com.sympauthy.business.grant.ToldSession
import com.sympauthy.business.scope.BuiltInGrantableScopeId
import com.sympauthy.business.securitycontext.ObservedPlace
import com.sympauthy.business.securitycontext.ObservedRequest
import com.sympauthy.business.securitycontext.UserSecurityContextManager
import com.sympauthy.business.securitycontext.toPlace
import com.sympauthy.business.sharedsignals.CredentialChangeType
import com.sympauthy.business.sharedsignals.CredentialType
import com.sympauthy.business.sharedsignals.SecurityEventManager
import com.sympauthy.config.audit.AuditConfig
import com.sympauthy.config.audit.EnabledAuditConfig
import com.sympauthy.data.audit.AuditEventEntity
import com.sympauthy.data.audit.AuditEventRepository
import com.sympauthy.platform.database.currentConnectionOrNull
import com.sympauthy.platform.queue.NewQueueItem
import com.sympauthy.platform.queue.QueueManager
import com.sympauthy.platform.telemetry.AuditRecordExporter
import com.sympauthy.platform.telemetry.ObservedRequestFilter.Companion.OBSERVED_REQUEST
import com.sympauthy.platform.telemetry.currentRequestAttributeOrNull
import com.sympauthy.platform.telemetry.currentRequestTraceOrNull
import io.micronaut.data.connection.ConnectionStatus
import io.micronaut.data.connection.ConnectionSynchronization
import io.micronaut.transaction.TransactionDefinition
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.flow.collect
import java.time.LocalDateTime
import java.util.*
import java.util.concurrent.ConcurrentHashMap

/**
 * Records the server's security events, each as the OCSF 1.9.0 event `docs/design/audit.md` shapes, and queues each
 * for the collector while telemetry exports logs.
 *
 * **An event is written in the transaction of the change it records**, so a change that rolls back takes its events
 * with it. Every method recording a success joins the caller's transaction, and opens one of its own where the
 * caller runs in none so that the event and its item commit together. A failure changes nothing, and is written in a
 * transaction of its own, which the refusal thrown after it does not roll back.
 *
 * **Every event one transaction writes shares one correlation id**, the change's, so a SIEM reads the events of a
 * sign-up or of an administrator's request together.
 *
 * **Every event a client's risk platform is told of is queued for its OpenID Shared Signals stream by the method
 * recording it**, drawn from the event it wrote and in the same transaction, so that an event is told exactly when it
 * is recorded — see `docs/design/shared-signals.md`.
 *
 * **Where the request behind an event came from, and its trace, are read off the request the change is made under**,
 * as a span reads them, rather than handed down from the route through every manager the change passes. An event
 * written outside a request — at startup, by a job — carries neither.
 */
@Singleton
open class AuditManager(
    @Inject private val auditEventRepository: AuditEventRepository,
    @Inject private val auditEventMapper: AuditEventMapper,
    @Inject private val auditUserResolver: AuditUserResolver,
    @Inject private val userSecurityContextManager: UserSecurityContextManager,
    @Inject private val queuedAuditEventMapper: QueuedAuditEventMapper,
    @Inject private val queueManager: QueueManager,
    @Inject private val auditRecordExporter: AuditRecordExporter,
    @Inject private val uncheckedAuditConfig: AuditConfig,
    @Inject private val securityEventManager: SecurityEventManager
) {

    /**
     * The correlation id of each transaction that wrote an event, until its connection closes.
     */
    private val correlationIds = ConcurrentHashMap<ConnectionStatus<*>, UUID>()

    /**
     * Record a Logon: the person [userId] signed in, through the flow session [sessionId], to the client [clientId],
     * or to the server where [clientId] is null. [grant] is the grant the sign-in opened, null where it opened none;
     * [isMfa] whether a second factor was proven, and [authFactor] the passkey that took part, where one did.
     *
     * The Logon carries the place the session proved its credential at, rather than the request completing it.
     */
    @Transactional
    open suspend fun recordLogon(
        sessionId: UUID,
        userId: UUID,
        clientId: String?,
        grant: Grant?,
        authProtocol: AuditAuthProtocol,
        isMfa: Boolean,
        authFactor: AuditAuthFactor? = null
    ) {
        val place = userSecurityContextManager.findProvenPlaceOrNull(sessionId) ?: currentPlaceOrNull()
        val resolved: ResolvedUsers = mutableMapOf()
        record(
            listOf(
                newEvent(
                    activity = AuditActivity.LOGON,
                    failure = null,
                    user = auditUserResolver.resolveUser(userId, AuditUserType.USER, resolved = resolved),
                    actor = auditUserResolver.resolveActor(AuditCause.Person(userId), resolved),
                    place = place
                ).copy(
                    service = auditUserResolver.resolveService(clientId),
                    authProtocol = authProtocol,
                    isMfa = isMfa,
                    authFactor = authFactor,
                    sessionId = grant?.id
                )
            )
        )
    }

    /**
     * Record a failed Logon against the account [userId], refused for [failure], to the client [clientId] or to the
     * server where it is null. [typedIdentifier] is the identifier as typed, on a sign-in by identifier and password,
     * and [authFactor] the passkey refused, where one was.
     *
     * Its own transaction, since the refusal thrown after it rolls back whatever its caller wrote.
     */
    @Transactional(propagation = TransactionDefinition.Propagation.REQUIRES_NEW)
    open suspend fun recordFailedLogon(
        userId: UUID,
        failure: AuditFailure,
        clientId: String?,
        authProtocol: AuditAuthProtocol,
        typedIdentifier: String? = null,
        authFactor: AuditAuthFactor? = null
    ) {
        record(
            listOf(
                newEvent(
                    activity = AuditActivity.LOGON,
                    failure = failure,
                    user = auditUserResolver.resolveUser(userId, AuditUserType.USER, typedIdentifier),
                    actor = null,
                    place = currentPlaceOrNull()
                ).copy(
                    service = auditUserResolver.resolveService(clientId),
                    authProtocol = authProtocol,
                    authFactor = authFactor
                )
            )
        )
    }

    /**
     * Record a failed Logon of the configured client [clientId], which failed to authenticate.
     *
     * Its own transaction, for the reason [recordFailedLogon] gives.
     */
    @Transactional(propagation = TransactionDefinition.Propagation.REQUIRES_NEW)
    open suspend fun recordFailedClientAuthentication(clientId: String) {
        record(
            listOf(
                newEvent(
                    activity = AuditActivity.LOGON,
                    failure = AuditFailure.INVALID_CREDENTIALS,
                    user = AuditUser(uid = clientId, name = null, type = AuditUserType.SERVICE, hasMfa = null),
                    actor = null,
                    place = currentPlaceOrNull()
                ).copy(
                    service = auditUserResolver.resolveService(clientId),
                    authProtocol = AuditAuthProtocol.OAUTH2
                )
            )
        )
    }

    /**
     * Record an Account Switch: a token exchange opened the act-as [grant], for its client to act as its person.
     */
    @Transactional
    open suspend fun recordAccountSwitch(grant: Grant) {
        val userId = grant.userId ?: return
        record(
            listOf(
                newEvent(
                    activity = AuditActivity.ACCOUNT_SWITCH,
                    failure = null,
                    user = auditUserResolver.resolveUser(userId, AuditUserType.USER),
                    actor = auditUserResolver.resolveActor(AuditCause.Client(grant.clientId)),
                    place = currentPlaceOrNull()
                ).copy(
                    service = auditUserResolver.resolveService(grant.clientId),
                    authProtocol = AuditAuthProtocol.OAUTH2,
                    sessionId = grant.id
                )
            )
        )
    }

    /**
     * Record a Logoff for each of [grants] a person is behind, revoked by [revokedBy] and [revokedById] as each
     * grant records it. A grant with no person behind it records nothing.
     *
     * Its actor is [revoker] where one is given, and is otherwise read from that cause and from the grant: see
     * [causeOfRevocation]. A caller passes [revoker] where it knows more than the grant records: a consent revoked
     * by an account of its own records the same id whether the person or an administrator revoked it.
     *
     * Each grant [toldSessions] maps by its id handed its client a session, and its Logoff is told to the client's
     * stream as a `session-revoked`, worth delivering for as long as the session says. A grant it does not name tells
     * nothing.
     */
    @Transactional
    open suspend fun recordLogoffs(
        grants: List<Grant>,
        revokedBy: GrantRevokedBy,
        revokedById: UUID?,
        revoker: AuditCause? = null,
        toldSessions: Map<UUID, ToldSession> = emptyMap()
    ) {
        val place = currentPlaceOrNull()
        // A revocation reaching many grants reads their people, and its actor, at once.
        val resolved: ResolvedUsers = mutableMapOf()
        auditUserResolver.resolveUsers(grants.mapNotNull(Grant::userId) + listOfNotNull(revokedById), resolved)
        val logoffs = grants.mapNotNull { grant ->
            val userId = grant.userId ?: return@mapNotNull null
            val authProtocol = if (BuiltInGrantableScopeId.OPENID in grant.grantedScopes) {
                AuditAuthProtocol.OPENID
            } else {
                AuditAuthProtocol.OAUTH2
            }
            newEvent(
                activity = AuditActivity.LOGOFF,
                failure = null,
                user = auditUserResolver.resolveUser(userId, AuditUserType.USER, resolved = resolved),
                actor = auditUserResolver.resolveActor(
                    revoker ?: causeOfRevocation(grant, userId, revokedBy, revokedById),
                    resolved
                ),
                place = place
            ).copy(
                service = auditUserResolver.resolveService(grant.clientId),
                authProtocol = authProtocol,
                sessionId = grant.id
            ).let { grant to it }
        }
        record(logoffs.map { it.second })
        securityEventManager.queueSessionRevoked(
            logoffs.filter { (grant, _) -> grant.id in toldSessions }.toMap(),
            toldSessions
        )
    }

    /**
     * Who revoked [grant] of the person [userId], as the cause it records says.
     *
     * An act-as grant was opened by its client, so a revocation its client made, directly or of the grant it was
     * exchanged from, is the client's alone. A revocation through the revocation endpoint, or a logout, is
     * otherwise the person's act through the client; a consent revoked names whoever revoked it.
     */
    internal fun causeOfRevocation(
        grant: Grant,
        userId: UUID,
        revokedBy: GrantRevokedBy,
        revokedById: UUID?
    ): AuditCause = when (revokedBy) {
        GrantRevokedBy.ADMIN -> revokedById?.let(AuditCause::Administrator) ?: AuditCause.Server
        GrantRevokedBy.CONSENT_REVOKED -> when (revokedById) {
            null -> AuditCause.Server
            userId -> AuditCause.Person(userId)
            else -> AuditCause.Administrator(revokedById)
        }
        GrantRevokedBy.AUTHORIZATION_CODE_REPLAYED -> AuditCause.Server
        GrantRevokedBy.PASSWORD_RESET -> AuditCause.Person(userId)
        GrantRevokedBy.PASSKEY_REMOVED -> revokedById?.let(AuditCause::Administrator) ?: AuditCause.Server
        GrantRevokedBy.CLIENT, GrantRevokedBy.LOGOUT -> if (grant.actorGrantId != null) {
            AuditCause.Client(grant.clientId)
        } else {
            AuditCause.PersonThroughClient(userId, grant.clientId)
        }
    }

    /**
     * Record an Assign Privileges: the person [userId] consented, in the flow, to [scopes] they had not consented to
     * before. Nothing is recorded where [scopes] is empty.
     */
    @Transactional
    open suspend fun recordPrivilegesAssigned(userId: UUID, scopes: List<String>) {
        if (scopes.isEmpty()) return
        recordUserManagement(AuditActivity.ASSIGN_PRIVILEGES, userId, AuditCause.Person(userId), privileges = scopes)
    }

    /**
     * Record a Remove Privileges: [cause] revoked the consent of the person [userId] to [scopes].
     */
    @Transactional
    open suspend fun recordPrivilegesRemoved(userId: UUID, scopes: List<String>, cause: AuditCause) {
        recordUserManagement(AuditActivity.REMOVE_PRIVILEGES, userId, cause, privileges = scopes)
    }

    /**
     * Record a Password Reset: the person [userId] replaced their password through the reset, told as a
     * `credential-change` updating a password.
     */
    @Transactional
    open suspend fun recordPasswordReset(userId: UUID) {
        val reset = recordUserManagement(AuditActivity.PASSWORD_RESET, userId, AuditCause.Person(userId))
        securityEventManager.queueCredentialChange(reset, CredentialType.PASSWORD, CredentialChangeType.UPDATE)
    }

    /**
     * Record a failed Password Reset of the account [userId], refused for [failure].
     *
     * Its own transaction, for the reason [recordFailedLogon] gives.
     */
    @Transactional(propagation = TransactionDefinition.Propagation.REQUIRES_NEW)
    open suspend fun recordFailedPasswordReset(userId: UUID, failure: AuditFailure) {
        record(
            listOf(
                newEvent(
                    activity = AuditActivity.PASSWORD_RESET,
                    failure = failure,
                    user = auditUserResolver.resolveUser(userId, AuditUserType.USER),
                    actor = null,
                    place = currentPlaceOrNull()
                )
            )
        )
    }

    /**
     * Record an Enable MFA Factors: the person [userId] enrolled a second factor of [authFactor], told as a
     * `credential-change` creating a credential of [credentialType].
     */
    @Transactional
    open suspend fun recordMfaFactorEnabled(
        userId: UUID,
        authFactor: AuditAuthFactor,
        credentialType: CredentialType
    ) {
        val enabled = recordUserManagement(
            AuditActivity.ENABLE_MFA_FACTORS, userId, AuditCause.Person(userId), authFactor = authFactor
        )
        securityEventManager.queueCredentialChange(enabled, credentialType, CredentialChangeType.CREATE)
    }

    /**
     * Record a Disable MFA Factors: [cause] removed a second factor of [authFactor] of the person [userId], told as a
     * `credential-change` deleting a credential of [credentialType].
     */
    @Transactional
    open suspend fun recordMfaFactorDisabled(
        userId: UUID,
        cause: AuditCause,
        authFactor: AuditAuthFactor,
        credentialType: CredentialType
    ) {
        val disabled = recordUserManagement(AuditActivity.DISABLE_MFA_FACTORS, userId, cause, authFactor = authFactor)
        securityEventManager.queueCredentialChange(disabled, credentialType, CredentialChangeType.DELETE)
    }

    /**
     * Record a Create: the account [userId] was created by the sign-up of its own person.
     */
    @Transactional
    open suspend fun recordUserCreated(userId: UUID) {
        recordUserManagement(AuditActivity.CREATE_USER, userId, AuditCause.Person(userId))
    }

    /**
     * Record an Update: [cause] made [changes] to the account [userId]. Nothing is recorded where [changes] holds
     * nothing.
     */
    @Transactional
    open suspend fun recordUserUpdated(userId: UUID, changes: AuditUserChanges, cause: AuditCause) {
        if (changes.isEmpty) return
        recordUserManagement(AuditActivity.UPDATE_USER, userId, cause, changes = changes)
    }

    /**
     * Record an Entity Management / Create: [cause] created the invitation [invitationId].
     */
    @Transactional
    open suspend fun recordInvitationCreated(invitationId: UUID, cause: AuditCause) {
        recordInvitation(AuditActivity.CREATE_ENTITY, invitationId, cause)
    }

    /**
     * Record an Entity Management / Deactivate: [cause] revoked the invitation [invitationId].
     */
    @Transactional
    open suspend fun recordInvitationRevoked(invitationId: UUID, cause: AuditCause) {
        recordInvitation(AuditActivity.DEACTIVATE_ENTITY, invitationId, cause)
    }

    private suspend fun recordUserManagement(
        activity: AuditActivity,
        userId: UUID,
        cause: AuditCause,
        privileges: List<String>? = null,
        changes: AuditUserChanges? = null,
        authFactor: AuditAuthFactor? = null
    ): AuditEvent {
        val resolved: ResolvedUsers = mutableMapOf()
        val event = newEvent(
            activity = activity,
            failure = null,
            user = auditUserResolver.resolveUser(userId, AuditUserType.USER, resolved = resolved),
            actor = auditUserResolver.resolveActor(cause, resolved),
            place = currentPlaceOrNull()
        ).copy(
            privileges = privileges,
            changes = changes,
            authFactor = authFactor
        )
        record(listOf(event))
        return event
    }

    private suspend fun recordInvitation(activity: AuditActivity, invitationId: UUID, cause: AuditCause) {
        record(
            listOf(
                newEvent(
                    activity = activity,
                    failure = null,
                    user = null,
                    actor = auditUserResolver.resolveActor(cause),
                    place = currentPlaceOrNull()
                ).copy(
                    invitationId = invitationId
                )
            )
        )
    }

    private suspend fun newEvent(
        activity: AuditActivity,
        failure: AuditFailure?,
        user: AuditUser?,
        actor: AuditActor?,
        place: ObservedPlace?
    ): AuditEvent = AuditEvent(
        id = UUID.randomUUID(),
        correlationId = currentCorrelationId(),
        time = LocalDateTime.now(),
        activity = activity,
        failure = failure,
        user = user,
        actor = actor,
        place = place,
        trace = currentRequestTraceOrNull()
    )

    /**
     * Write [events] in the caller's transaction, and queue each for the collector where telemetry exports logs. An
     * event written while it does not is never sent.
     */
    private suspend fun record(events: List<AuditEvent>) {
        if (events.isEmpty()) return
        val documents = events.map(auditEventMapper::toOcsfDocument)
        val entities = events.zip(documents) { event, document ->
            AuditEventEntity(
                id = event.id,
                creationDate = event.time,
                event = auditEventMapper.toText(document),
                traceId = event.trace?.traceId,
                spanId = event.trace?.spanId
            )
        }
        auditEventRepository.saveAll(entities).collect()
        if (!auditRecordExporter.isExportOn) return
        val retention = (uncheckedAuditConfig as? EnabledAuditConfig)?.retention
        queueManager.enqueueAll(
            events.zip(documents) { event, document ->
                NewQueueItem(
                    destination = AuditDeliverer.DESTINATION,
                    kind = AuditDeliverer.KIND,
                    payload = queuedAuditEventMapper.toPayload(
                        QueuedAuditEvent(
                            eventName = event.activity.eventName,
                            failed = event.failure != null,
                            time = event.time,
                            event = document,
                            trace = event.trace
                        )
                    ),
                    maxAge = retention
                )
            }
        )
    }

    /**
     * The id of the change the caller's transaction makes: one per transaction, drawn by its first event and
     * forgotten once its connection closes. A caller outside a transaction makes a change of its own.
     */
    private suspend fun currentCorrelationId(): UUID {
        val connection = currentConnectionOrNull() ?: return UUID.randomUUID()
        correlationIds[connection]?.let { return it }
        val correlationId = UUID.randomUUID()
        correlationIds[connection] = correlationId
        connection.registerSynchronization(object : ConnectionSynchronization {
            override fun afterClosed() {
                correlationIds.remove(connection)
            }
        })
        return correlationId
    }

    private suspend fun currentPlaceOrNull(): ObservedPlace? =
        (currentRequestAttributeOrNull(OBSERVED_REQUEST) as? ObservedRequest)?.toPlace()
}
