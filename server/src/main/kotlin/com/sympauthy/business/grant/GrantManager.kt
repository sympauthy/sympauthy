package com.sympauthy.business.grant

import com.sympauthy.api.exception.OAuth2Exception
import com.sympauthy.api.exception.oauth2ExceptionOf
import com.sympauthy.business.audit.AuditCause
import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.authorization.RequestedClaims
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.client.GrantType
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.interactiveFlowSessionConcurrentModificationExceptionOf
import com.sympauthy.business.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2Authorize
import com.sympauthy.business.oauth2.OAuth2ErrorCode.INVALID_GRANT
import com.sympauthy.business.scope.BuiltInGrantableScopeId
import com.sympauthy.business.sharedsignals.SecurityEventManager
import com.sympauthy.business.token.AuthenticationToken
import com.sympauthy.business.token.LogoutTokenManager
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserManager
import com.sympauthy.config.auth.AuthConfig
import com.sympauthy.config.auth.orThrow
import com.sympauthy.data.grant.GrantEntity
import com.sympauthy.data.grant.GrantRepository
import com.sympauthy.data.grant.findMatching
import com.sympauthy.platform.isRowAlreadyThere
import com.sympauthy.platform.lock.LockKey
import com.sympauthy.platform.lock.LockManager
import com.sympauthy.platform.telemetry.SpanReference
import com.sympauthy.platform.telemetry.TokenMetrics
import com.sympauthy.platform.wireName
import io.micronaut.transaction.TransactionDefinition
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.flow.toList
import java.time.Duration
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.*

/**
 * Opens the grants tokens are issued under, checks one presented to it, and revokes them.
 *
 * Every revocation reaches only a grant still live, and is written holding the lock over the account of the
 * grant's person, except that revoking a grant reaches the act-as grants exchanged from it without the lock
 * over the accounts they act as. Which grants are live, and why the lock is taken and that one is not, is
 * `docs/design/grants.md`.
 *
 * Every revocation queues, in its own transaction, the logout tokens and the `session-revoked` events the grants
 * carrying `openid` it took out of service send their clients, as `docs/design/grants.md` has a client told.
 */
@Singleton
open class GrantManager(
    @Inject private val grantRepository: GrantRepository,
    @Inject private val grantMapper: GrantMapper,
    @Inject private val lockManager: LockManager,
    @Inject private val userManager: UserManager,
    @Inject private val uncheckedAuthConfig: AuthConfig,
    @Inject private val tokenMetrics: TokenMetrics,
    @Inject private val logoutTokenManager: LogoutTokenManager,
    @Inject private val clientManager: ClientManager,
    @Inject private val auditManager: AuditManager,
    @Inject private val securityEventManager: SecurityEventManager
) {

    /**
     * Return the [Grant] identified by [id], null where there is none.
     */
    suspend fun findByIdOrNull(id: UUID): Grant? {
        return grantRepository.findById(id)?.let(grantMapper::toGrant)
    }

    /**
     * Return the [Grant] identified by [id] with where it stands now, null where there is none — which
     * includes a grant the cleanup job has already collected.
     *
     * The grant and whether it is live are read from one snapshot, so a revocation committing between the two
     * reads cannot have the grant read as neither live nor revoked.
     */
    @Transactional(readOnly = true, isolation = TransactionDefinition.Isolation.REPEATABLE_READ)
    open suspend fun findWithStatusByIdOrNull(id: UUID): GrantWithStatus? {
        val now = LocalDateTime.now()
        val grant = findByIdOrNull(id) ?: return null
        val live = grantRepository.findLiveByIdAt(id, now) != null
        return GrantWithStatus(grant, getStatus(grant, live, now))
    }

    /**
     * List every grant this server still holds, revoked, expired and lapsed ones included, each with where it
     * stands now.
     *
     * The grants and the ones still live are read from one snapshot, so a grant opened or revoked between the
     * two reads cannot be read as lapsed.
     */
    @Transactional(readOnly = true, isolation = TransactionDefinition.Isolation.REPEATABLE_READ)
    open suspend fun listWithStatus(): List<GrantWithStatus> {
        val now = LocalDateTime.now()
        val grants = grantRepository.findAll().toList().map(grantMapper::toGrant)
        val liveIds = grantRepository.findLiveIdsAt(now).toSet()
        return grants.map { GrantWithStatus(it, getStatus(it, it.id in liveIds, now)) }
    }

    /**
     * List the identifiers of the clients the stored grants were opened for, whether the configuration still
     * declares them or not.
     */
    suspend fun listClientIds(): List<String> = grantRepository.findDistinctClientIds()

    /**
     * List the identifiers of the audiences the stored grants were opened for, whether the configuration still
     * declares them or not.
     */
    suspend fun listAudienceIds(): List<String> = grantRepository.findDistinctAudienceIds()

    /**
     * Where [grant] stands at [now], given whether it is [live] — whether a revocation written at [now] would
     * reach it.
     *
     * A grant read as not live is told apart by what is recorded on it, in the order [GrantStatus] gives: revoked
     * first, then past its lifetime, and lapsed otherwise.
     */
    internal fun getStatus(grant: Grant, live: Boolean, now: LocalDateTime): GrantStatus = when {
        live -> GrantStatus.LIVE
        grant.revoked -> GrantStatus.REVOKED
        grant.expirationDate?.isBefore(now) == true -> GrantStatus.EXPIRED
        else -> GrantStatus.LAPSED
    }

    /**
     * Whether [grant] was opened for [client], and for the audience [client] belongs to now:
     * [GrantOpenedForResult.OpenedForAnotherClient] where it was opened for another client, and
     * [GrantOpenedForResult.OpenedForAnotherAudience] where [client] has since moved to another audience.
     * Why a grant is the audience's it was opened for is `docs/design/grants.md`.
     */
    fun verifyOpenedFor(grant: Grant, client: Client): GrantOpenedForResult = when {
        grant.clientId != client.id -> GrantOpenedForResult.OpenedForAnotherClient(
            grantClientId = grant.clientId,
            clientId = client.id
        )
        grant.audienceId != client.audience.id -> GrantOpenedForResult.OpenedForAnotherAudience(
            grantAudienceId = grant.audienceId,
            clientId = client.id,
            clientAudienceId = client.audience.id
        )
        else -> GrantOpenedForResult.Opened
    }

    /**
     * Refuse [grant] unless it was opened for [client], and for the audience [client] belongs to now, as an
     * `OAuth2Exception` carrying `invalid_grant`: `token.mismatching_client` where it was opened for another
     * client, and `grant.mismatching_audience` where [client] has since moved to another audience.
     */
    fun checkOpenedFor(grant: Grant, client: Client) {
        val openedFor = verifyOpenedFor(grant, client)
        if (openedFor is GrantOpenedForResult.Refused) {
            throw openedFor.toOAuth2Exception()
        }
    }

    /**
     * Refuse [grant] unless it is live, as an `OAuth2Exception` carrying `invalid_grant`: `grant.revoked`
     * where it has been revoked, and `grant.expired` where it is past its lifetime.
     */
    fun checkLive(grant: Grant) {
        when {
            grant.revoked -> throw oauth2ExceptionOf(INVALID_GRANT, "grant.revoked")
            grant.expired -> throw oauth2ExceptionOf(INVALID_GRANT, "grant.expired", "description.grant.expired")
        }
    }

    /**
     * Refuse [grant] where it names a user that is not an account this server has finished creating, as an
     * `OAuth2Exception` carrying `invalid_grant` and `grant.invalid_user`. A grant naming no user passes.
     *
     * The account is read through the reader of committed accounts alone, which answers an unfinished one as
     * no account at all.
     */
    suspend fun checkUserPromoted(grant: Grant) {
        val userId = grant.userId ?: return
        userManager.findByIdOrNull(userId)
            ?: throw oauth2ExceptionOf(INVALID_GRANT, "grant.invalid_user", "description.grant.invalid_user")
    }

    /**
     * Open the grant the authorization [session] completes issues its code under, from what the session's
     * [oauth2] request record holds once the flow is complete: the scopes granted and consented, when [userId]
     * authenticated, and the claims the request named. Every token the exchange of that code issues, and every
     * refresh descended from them, stands under it.
     *
     * [audienceId] identifies the audience the grant is opened for, which is the audience of the client the
     * authorization was requested by, and [consentId] the consent it is opened under, which the authorization
     * recorded for its client: revoking that consent revokes the grant, whatever its client is later declared to be.
     *
     * A session opens one grant: the unique index over the session a grant came from refuses a second, and
     * with the grant written as the session completes, the request refused is one whose completion lost to a
     * concurrent one. It throws `auth.interactive_flow_session.concurrent_modification`, as the version check
     * after it would, so it is routed by where the winner left the session.
     * Every other way the write can be refused travels on as this server's own failure.
     */
    suspend fun createAuthorizationCodeGrant(
        session: InteractiveFlowSession,
        oauth2: InteractiveFlowSessionTypeOAuth2Authorize,
        userId: UUID,
        audienceId: String,
        consentId: UUID
    ): Grant = try {
        createGrant(
            userId = userId,
            clientId = oauth2.clientId,
            audienceId = audienceId,
            grantType = GrantType.AUTHORIZATION_CODE,
            grantedScopes = oauth2.grantedScopes ?: emptyList(),
            grantedAt = oauth2.grantedAt,
            grantedBy = oauth2.grantedBy?.name,
            consentedScopes = oauth2.consentedScopes ?: emptyList(),
            consentedAt = oauth2.consentedAt,
            consentedBy = oauth2.consentedBy?.name,
            consentId = consentId,
            clientScopes = emptyList(),
            authenticationDate = oauth2.authenticationDate,
            passwordId = oauth2.passwordId,
            passkeyId = oauth2.passkeyId,
            requestedClaims = oauth2.requestedClaims,
            sessionId = session.id,
            sessionStartedBy = session.startedBy,
            actorGrantId = null
        )
    } catch (failure: Exception) {
        if (!failure.isRowAlreadyThere()) {
            throw failure
        }
        throw interactiveFlowSessionConcurrentModificationExceptionOf(session)
    }

    /**
     * Open the grant a `client_credentials` request issues its token under, holding the [clientScopes]
     * granted to the client identified by [clientId] and no person.
     *
     * [audienceId] identifies the audience the grant is opened for, which is the client's own.
     */
    suspend fun createClientCredentialsGrant(
        clientId: String,
        audienceId: String,
        clientScopes: List<String>
    ): Grant = createGrant(
        userId = null,
        clientId = clientId,
        audienceId = audienceId,
        grantType = GrantType.CLIENT_CREDENTIALS,
        grantedScopes = emptyList(),
        grantedAt = null,
        grantedBy = null,
        consentedScopes = emptyList(),
        consentedAt = null,
        consentedBy = null,
        clientScopes = clientScopes,
        authenticationDate = null,
        passwordId = null,
        requestedClaims = RequestedClaims.NONE,
        sessionId = null,
        sessionStartedBy = null,
        actorGrantId = null
    )

    /**
     * Open the grant a token exchange (RFC 8693) issues its act-as token under: the person [userId] acted
     * as by the client holding [actorToken], for the audience identified by [audienceId], which is that
     * client's own.
     *
     * It holds no scope, since an act-as rule grants none, and no authentication date, since nobody proved
     * a credential of the person here. It records the grant of [actorToken], which revoking revokes this
     * grant too. It expires no later than [actorToken], for the reason `docs/design/grants.md` gives.
     */
    suspend fun createTokenExchangeGrant(
        userId: UUID,
        audienceId: String,
        actorToken: AuthenticationToken
    ): Grant = createGrant(
        userId = userId,
        clientId = actorToken.grant.clientId,
        audienceId = audienceId,
        grantType = GrantType.TOKEN_EXCHANGE,
        grantedScopes = emptyList(),
        grantedAt = null,
        grantedBy = null,
        consentedScopes = emptyList(),
        consentedAt = null,
        consentedBy = null,
        clientScopes = emptyList(),
        authenticationDate = null,
        passwordId = null,
        requestedClaims = RequestedClaims.NONE,
        sessionId = null,
        sessionStartedBy = null,
        actorGrantId = actorToken.grant.id,
        latestExpirationDate = actorToken.expirationDate
    )

    /**
     * Write a new grant, opened now, and give it the lifetime `auth.grant.expiration` configures, ending no
     * later than [latestExpirationDate] where one is passed.
     *
     * Throws `user.not_found` or `user.not_promoted` where [userId] names no account this server has finished
     * creating, as [UserManager.checkPromoted] does.
     */
    @Suppress("LongParameterList")
    internal suspend fun createGrant(
        userId: UUID?,
        clientId: String,
        audienceId: String,
        grantType: GrantType,
        grantedScopes: List<String>,
        grantedAt: LocalDateTime?,
        grantedBy: String?,
        consentedScopes: List<String>,
        consentedAt: LocalDateTime?,
        consentedBy: String?,
        consentId: UUID? = null,
        clientScopes: List<String>,
        authenticationDate: LocalDateTime?,
        passwordId: UUID?,
        passkeyId: UUID? = null,
        requestedClaims: RequestedClaims,
        sessionId: UUID?,
        sessionStartedBy: SpanReference?,
        actorGrantId: UUID?,
        latestExpirationDate: LocalDateTime? = null
    ): Grant {
        userId?.let { userManager.checkPromoted(it) }
        val authConfig = uncheckedAuthConfig.orThrow()
        val creationDate = LocalDateTime.now()
        val entity = GrantEntity(
            userId = userId,
            clientId = clientId,
            audienceId = audienceId,
            grantType = grantType.wireName,
            grantedScopes = grantedScopes.toTypedArray(),
            grantedAt = grantedAt,
            grantedBy = grantedBy,
            consentedScopes = consentedScopes.toTypedArray(),
            consentedAt = consentedAt,
            consentedBy = consentedBy,
            consentId = consentId,
            clientScopes = clientScopes.toTypedArray(),
            authenticationDate = authenticationDate,
            passwordId = passwordId,
            passkeyId = passkeyId,
            requestedIdTokenClaims = requestedClaims.idTokenClaimIds.toTypedArray(),
            requestedUserinfoClaims = requestedClaims.userInfoClaimIds.toTypedArray(),
            sessionId = sessionId,
            sessionStartedByTraceId = sessionStartedBy?.traceId,
            sessionStartedBySpanId = sessionStartedBy?.spanId,
            actorGrantId = actorGrantId,
            creationDate = creationDate,
            expirationDate = listOfNotNull(
                authConfig.grant.expiration?.let(creationDate::plus),
                latestExpirationDate
            ).minOrNull()
        )
        return grantMapper.toGrant(grantRepository.save(entity))
    }

    /**
     * Revoke the [grant], and every grant a token exchange opened from one of its tokens.
     *
     * A grant already revoked keeps who revoked it first and when, and one that lapsed is left as it lapsed;
     * either way nothing is written to it, and nothing to the grants opened from it that are in the same
     * state.
     *
     * The grants are selected and written holding the lock over the account of [grant]'s person, which is
     * released only when they commit: a refresh or a code exchange under [grant] either has its tokens committed
     * before the revocation judges whether the grant is live, or waits and reads what the revocation wrote. The
     * logout tokens and events the revocation sends are written in the same transaction, so that they leave only
     * once it has committed.
     */
    @Transactional
    open suspend fun revokeGrant(grant: Grant, revokedBy: GrantRevokedBy, revokedById: UUID?) {
        lockManager.withLock(listOfNotNull(grant.userId?.let(LockKey::User))) {
            val now = LocalDateTime.now()
            val ids = findLiveIdsWithExchangedFrom(listOf(grant.id), now)
            val revoked = revokeByIds(ids, now, revokedBy, revokedById)
            // An act-as grant is opened for the client holding the grant it was exchanged from.
            tokenMetrics.recordRevocations(revokedBy.metricName, grant.clientId, revoked)
        }
    }

    /**
     * Revoke every grant [criteria] reach, and every grant a token exchange opened from one of their tokens,
     * and return how many of them were still live.
     *
     * A grant already revoked, past its lifetime or lapsed is left as it is and not counted, as
     * [revokeGrant] leaves it; the grants opened from it are reached all the same.
     *
     * The grants are read again once the lock over their accounts is held, and those of an account it does
     * not cover — opened since the first read — are left to a revocation made after them. The accounts
     * [GrantRevocationCriteria.userIds] names are locked whether they hold a grant yet or not, so a grant
     * opened for one of them before the lock is taken is reached.
     *
     * It takes identifiers rather than the records they name, and resolves none of them: a client or an
     * audience the configuration no longer declares still has grants to revoke, which resolving it would
     * refuse, and an identifier no grant carries reaches nothing.
     *
     * The grants are selected and written holding the lock over every account they reach, which is released only
     * when the last of them commits: a refresh or a code exchange under one of those grants either has its tokens
     * committed before the revocation judges which grants are live, or waits and reads what it wrote. The
     * chunks commit together, so a failure part-way revokes none of the grants rather than some of them, and so do
     * the logout tokens and events they send, which leave only once it has committed.
     */
    @Transactional
    open suspend fun revokeGrants(
        criteria: GrantRevocationCriteria,
        revokedBy: GrantRevokedBy,
        revokedById: UUID?
    ): Int {
        val users = (criteria.userIds.orEmpty() + findMatching(criteria).mapNotNull(GrantEntity::userId)).toSet()
        return lockManager.withLock(users.map(LockKey::User)) {
            val matchedIds = findMatching(criteria)
                .filter { it.userId == null || it.userId in users }
                .mapNotNull(GrantEntity::id)
            val now = LocalDateTime.now()
            val ids = findLiveIdsWithExchangedFrom(matchedIds, now)
            revokeByIds(ids, now, revokedBy, revokedById)
        }.also { tokenMetrics.recordRevocations(revokedBy.metricName, null, it) }
    }

    /**
     * The identifiers of the grants among [ids], and of the grants a token exchange opened from a token of one of
     * them, that a revocation written at [revokedAt] would reach, each once.
     */
    private suspend fun findLiveIdsWithExchangedFrom(ids: List<UUID>, revokedAt: LocalDateTime): List<UUID> =
        ids.chunked(REVOCATION_CHUNK_SIZE).flatMap { chunk ->
            grantRepository.findLiveIdsByIdInAt(chunk, revokedAt) +
                grantRepository.findLiveIdsByActorGrantIdInAt(chunk, revokedAt)
        }.distinct()

    /**
     * Revoke the grants [ids] at [revokedAt], each that is still live then, record a Logoff for each a person is
     * behind, which queues the `session-revoked` events they send, queue the logout tokens they send, and return how
     * many there were. [revoker] names who revoked them where the grants' record cannot, as
     * [AuditManager.recordLogoffs] takes it.
     *
     * Only the grants this revocation wrote are recorded and sent a logout token or an event. A grant another
     * revocation took out of service between the select and the write — an act-as grant, revoked without its
     * person's lock — is read back carrying that revocation, which records it.
     */
    private suspend fun revokeByIds(
        ids: List<UUID>,
        revokedAt: LocalDateTime,
        revokedBy: GrantRevokedBy,
        revokedById: UUID?,
        revoker: AuditCause? = null
    ): Int {
        // Written to the microsecond both dialects keep, so that the grants read back are told apart by it.
        val writtenAt = revokedAt.truncatedTo(ChronoUnit.MICROS)
        val revoked = ids.chunked(REVOCATION_CHUNK_SIZE)
            .sumOf { grantRepository.updateRevokedAtByIdIn(it, writtenAt, revokedBy.name, revokedById) }
        val grants = ids.chunked(REVOCATION_CHUNK_SIZE)
            .flatMap { grantRepository.findByIdIn(it) }
            .map(grantMapper::toGrant)
            .filter { it.revokedAt == writtenAt && it.revokedBy == revokedBy && it.revokedById == revokedById }
        val toldSessions = findToldSessions(grants)
        auditManager.recordLogoffs(
            grants = grants,
            revokedBy = revokedBy,
            revokedById = revokedById,
            revoker = revoker,
            toldSessions = toldSessions.mapKeys { (grant, _) -> grant.id }
        )
        toldSessions.entries.groupBy { (_, session) -> session.client }.forEach { (client, sessions) ->
            val maxAges = sessions.associate { (grant, session) -> grant to session.maxAge }
            logoutTokenManager.queueLogoutTokens(client, maxAges)
        }
        return revoked
    }

    /**
     * The session each grant among [grants] gave its client, where the client is told it ended: a grant carrying
     * `openid` that handed its client an id token, which is what gave the client a session to end, of a client sent a
     * logout token or a `session-revoked`. A grant still waiting for its code to be exchanged holds no token.
     *
     * [grants] are the grants a revocation selected as live and then wrote, both under its lock. A grant carrying
     * `openid` names a person, and every revocation reaching it holds that person's lock, so none of them was taken
     * out of service by another revocation in between. An act-as grant is revoked without the lock over the person
     * it acts as, but carries no `openid`.
     *
     * A session is worth telling of until the grant would have lapsed on its own: past the latest expiry among its
     * tokens and its codes, and past its lifetime, nothing under it could still be used. A grant holding a token that
     * never expires, with no lifetime, is worth telling of for ever. The time left is measured once, so a logout token
     * and a `session-revoked` telling of one session are worth delivering for as long.
     */
    private suspend fun findToldSessions(grants: List<Grant>): Map<Grant, ToldSession> {
        val revokedByClient = grants
            .filter { BuiltInGrantableScopeId.OPENID in it.grantedScopes }
            .groupBy(Grant::clientId)
            .mapNotNull { (clientId, grants) ->
                clientManager.findClientByIdOrNull(clientId)
                    ?.takeIf { logoutTokenManager.isSentFor(it) || securityEventManager.isSessionRevokedSentFor(it) }
                    ?.let { it to grants }
            }
        if (revokedByClient.isEmpty()) return emptyMap()
        val lifetimes = revokedByClient.flatMap { (_, grants) -> grants.map(Grant::id) }
            .chunked(REVOCATION_CHUNK_SIZE)
            .flatMap { grantRepository.findLifetimesByIdIn(it) }
            .associateBy { it.grantId }
        // Measured against this instance's clock, as the expiry of every token under the grant was written.
        val now = LocalDateTime.now()
        return revokedByClient.flatMap { (client, grants) ->
            grants.mapNotNull { grant ->
                val lifetime = lifetimes[grant.id]?.takeIf { it.tokenCount > 0 } ?: return@mapNotNull null
                val lapseDate = if (lifetime.unexpiringTokenCount > 0) {
                    null
                } else {
                    listOfNotNull(lifetime.latestTokenExpirationDate, lifetime.latestCodeExpirationDate).maxOrNull()
                }
                val expirationDate = listOfNotNull(lapseDate, grant.expirationDate).minOrNull()
                grant to ToldSession(
                    client = client,
                    maxAge = expirationDate?.let { Duration.between(now, it).coerceAtLeast(Duration.ZERO) }
                )
            }
        }.toMap()
    }

    private suspend fun findMatching(criteria: GrantRevocationCriteria): List<GrantEntity> =
        grantRepository.findMatching(
            ids = criteria.grantIds,
            userIds = criteria.userIds,
            clientIds = criteria.clientIds,
            audienceIds = criteria.audienceIds
        )

    /**
     * Revoke every grant of [userId] opened by proving one of the passwords identified by [passwordIds] that is
     * still live, recording it as revoked by [GrantRevokedBy.PASSWORD_RESET] at [revokedAt], and return how many
     * there were.
     *
     * A grant opened through a provider, or by proving another password, is not reached, for the reason
     * `docs/design/grants.md` gives.
     *
     * The grants are selected and written holding the lock over the account of [userId], which is released only
     * when they commit: a refresh or a code exchange under one of those grants either has its tokens committed
     * before the revocation judges which grants are live, or waits and reads what it wrote. The logout tokens and
     * events the revocation sends are written in the same transaction, so that they leave only once it has
     * committed.
     */
    @Transactional
    open suspend fun revokeGrantsByPasswords(
        userId: UUID,
        passwordIds: List<UUID>,
        revokedAt: LocalDateTime
    ): Int {
        if (passwordIds.isEmpty()) return 0
        return lockManager.withLock(listOf(LockKey.User(userId))) {
            val ids = grantRepository.findLiveIdsByPasswordIdInAt(passwordIds, revokedAt)
            revokeByIds(ids, revokedAt, GrantRevokedBy.PASSWORD_RESET, null)
        }.also { tokenMetrics.recordRevocations(GrantRevokedBy.PASSWORD_RESET.metricName, null, it) }
    }

    /**
     * Revoke every grant of [userId] opened by proving the passkey identified by [passkeyId] that is still live,
     * recording it as revoked by [GrantRevokedBy.PASSKEY_REMOVED] at [revokedAt] and by the administrator [revokedById]
     * where one removed it, and return how many there were.
     *
     * A grant another credential opened is not reached, a grant whose second factor the passkey answered among them,
     * for the reason `docs/design/grants.md` gives.
     *
     * The grants are selected and written holding the lock over the account of [userId], which is released only
     * when they commit, for the reason [revokeGrantsByPasswords] holds it. The logout tokens and events the revocation
     * sends are written in the same transaction, so that they leave only once it has committed.
     */
    @Transactional
    open suspend fun revokeGrantsByPasskey(
        userId: UUID,
        passkeyId: UUID,
        revokedAt: LocalDateTime,
        revokedById: UUID?
    ): Int {
        return lockManager.withLock(listOf(LockKey.User(userId))) {
            val ids = grantRepository.findLiveIdsByPasskeyIdAt(passkeyId, revokedAt)
            revokeByIds(ids, revokedAt, GrantRevokedBy.PASSKEY_REMOVED, revokedById)
        }.also { tokenMetrics.recordRevocations(GrantRevokedBy.PASSKEY_REMOVED.metricName, null, it) }
    }

    /**
     * Revoke every grant of [userId] opened under the consent identified by [consentId] that is still live, recording
     * it as revoked at [revokedAt], and return how many there were. [revoker] names who revoked them, as
     * [AuditManager.recordLogoffs] takes it.
     *
     * A grant rests on the consent it was opened under whatever its client is later declared to be, and an act-as
     * grant rests on none, so it is never among them; see `docs/design/grants.md`.
     *
     * The grants are selected and written holding the lock over the account of [userId], which is released only
     * when they commit: a refresh or a code exchange under one of those grants either has its tokens committed
     * before the revocation judges which grants are live, or waits and reads what it wrote. The logout tokens and
     * events the revocation sends are written in the same transaction, so that they leave only once it has
     * committed.
     */
    @Transactional
    open suspend fun revokeGrantsByConsent(
        userId: UUID,
        consentId: UUID,
        revokedAt: LocalDateTime,
        revokedBy: GrantRevokedBy,
        revokedById: UUID?,
        revoker: AuditCause? = null
    ): Int {
        return lockManager.withLock(listOf(LockKey.User(userId))) {
            val ids = grantRepository.findLiveIdsByConsentIdAt(consentId = consentId, revokedAt = revokedAt)
            revokeByIds(ids, revokedAt, revokedBy, revokedById, revoker)
        }.also { tokenMetrics.recordRevocations(revokedBy.metricName, null, it) }
    }
}

/**
 * How many grants one statement of a revocation names, which keeps a revocation reaching every grant of a
 * client under the number of parameters a statement may bind.
 */
private const val REVOCATION_CHUNK_SIZE = 1000

/**
 * What a revocation is recorded under on `revoked_by`.
 */
private val GrantRevokedBy.metricName: String
    get() = name.lowercase()

/**
 * This refusal as the protocol error the token endpoint answers it with: `invalid_grant`, under the code, the
 * description and the values of the refusal.
 */
fun GrantOpenedForResult.Refused.toOAuth2Exception() = OAuth2Exception(
    errorCode = INVALID_GRANT,
    detailsId = detailsId,
    descriptionId = descriptionId,
    values = values
)
