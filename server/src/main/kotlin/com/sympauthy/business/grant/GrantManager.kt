package com.sympauthy.business.grant

import com.sympauthy.api.exception.OAuth2Exception
import com.sympauthy.api.exception.oauth2ExceptionOf
import com.sympauthy.business.authorization.RequestedClaims
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.client.GrantType
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.interactiveFlowSessionConcurrentModificationExceptionOf
import com.sympauthy.business.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2Authorize
import com.sympauthy.business.oauth2.OAuth2ErrorCode.INVALID_GRANT
import com.sympauthy.business.scope.BuiltInGrantableScopeId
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
 * Every revocation queues, in its own transaction, the logout tokens the grants carrying `openid` it took out of
 * service send their clients, as `docs/design/grants.md` has a client told.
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
    @Inject private val clientManager: ClientManager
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
     * authorization was requested by.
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
        audienceId: String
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
            clientScopes = emptyList(),
            authenticationDate = oauth2.authenticationDate,
            passwordId = oauth2.passwordId,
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
        clientScopes: List<String>,
        authenticationDate: LocalDateTime?,
        passwordId: UUID?,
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
            clientScopes = clientScopes.toTypedArray(),
            authenticationDate = authenticationDate,
            passwordId = passwordId,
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
     * Both updates are written holding the lock over the account of [grant]'s person, which is released only
     * when they commit: a refresh or a code exchange under [grant] either has its tokens committed before the
     * revocation judges whether the grant is live, or waits and reads what the revocation wrote. The logout tokens
     * the revocation sends are written in the same transaction, so that they leave only once it has committed.
     */
    @Transactional
    open suspend fun revokeGrant(grant: Grant, revokedBy: GrantRevokedBy, revokedById: UUID?) {
        lockManager.withLock(listOfNotNull(grant.userId?.let(LockKey::User))) {
            val now = nowForRevocation()
            val revoked = grantRepository.updateRevokedAt(
                id = grant.id,
                revokedAt = now,
                revokedBy = revokedBy.name,
                revokedById = revokedById
            )
            val actorGrantsRevoked = grantRepository.updateRevokedAtByActorGrantId(
                actorGrantId = grant.id,
                revokedAt = now,
                revokedBy = revokedBy.name,
                revokedById = revokedById
            )
            queueLogoutTokens(listOfNotNull(grant.userId), now)
            // An act-as grant is opened for the client holding the grant it was exchanged from.
            tokenMetrics.recordRevocations(revokedBy.metricName, grant.clientId, revoked + actorGrantsRevoked)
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
     * The updates are written holding the lock over every account they reach, which is released only when the
     * last of them commits: a refresh or a code exchange under one of those grants either has its tokens
     * committed before the revocation judges which grants are live, or waits and reads what it wrote. The
     * chunks commit together, so a failure part-way revokes none of the grants rather than some of them, and so do
     * the logout tokens they send, which leave only once it has committed.
     */
    @Transactional
    open suspend fun revokeGrants(
        criteria: GrantRevocationCriteria,
        revokedBy: GrantRevokedBy,
        revokedById: UUID?
    ): Int {
        val users = (criteria.userIds.orEmpty() + findMatching(criteria).mapNotNull(GrantEntity::userId)).toSet()
        return lockManager.withLock(users.map(LockKey::User)) {
            val ids = findMatching(criteria)
                .filter { it.userId == null || it.userId in users }
                .mapNotNull(GrantEntity::id)
            val now = nowForRevocation()
            ids.chunked(REVOCATION_CHUNK_SIZE).sumOf { chunk ->
                grantRepository.updateRevokedAtByIdIn(chunk, now, revokedBy.name, revokedById) +
                    grantRepository.updateRevokedAtByActorGrantIdIn(chunk, now, revokedBy.name, revokedById)
            }.also { queueLogoutTokens(users, now) }
        }.also { tokenMetrics.recordRevocations(revokedBy.metricName, null, it) }
    }

    /**
     * Queue a logout token for every grant of [userIds] that the revocation written at [revokedAt] took out of
     * service, carries `openid`, and handed its client an id token, which is what gave the client a session for a
     * logout token to end: a grant still waiting for its code to be exchanged holds no token.
     *
     * It reads back the grants the revocation wrote [revokedAt] on, so the lock over [userIds] has to be held: it
     * keeps every other revocation of a grant carrying `openid` from writing meanwhile. An act-as grant names the
     * person it acts as and is revoked without their lock, but carries no `openid`; a grant naming no person carries
     * none either, and is not looked for.
     *
     * Each token is worth delivering until the grant would have lapsed on its own: past the latest expiry among its
     * tokens and its codes, and past its lifetime, nothing under it could still be used. A grant holding a token that
     * never expires, with no lifetime, has one worth delivering for ever.
     */
    private suspend fun queueLogoutTokens(userIds: Collection<UUID>, revokedAt: LocalDateTime) {
        val revokedByClient = userIds.chunked(REVOCATION_CHUNK_SIZE)
            .flatMap { grantRepository.findByUserIdInAndRevokedAt(it, revokedAt) }
            .map(grantMapper::toGrant)
            .filter { BuiltInGrantableScopeId.OPENID in it.grantedScopes }
            .groupBy(Grant::clientId)
            .mapNotNull { (clientId, grants) ->
                val client = clientManager.findClientByIdOrNull(clientId)
                client?.takeIf { logoutTokenManager.isSentFor(it) }?.let { it to grants }
            }
        if (revokedByClient.isEmpty()) return
        val lifetimes = revokedByClient.flatMap { (_, grants) -> grants.map(Grant::id) }
            .chunked(REVOCATION_CHUNK_SIZE)
            .flatMap { grantRepository.findLifetimesByIdIn(it) }
            .associateBy { it.grantId }
        revokedByClient.forEach { (client, grants) ->
            val expirationDates = grants.mapNotNull { grant ->
                val lifetime = lifetimes[grant.id]?.takeIf { it.tokenCount > 0 } ?: return@mapNotNull null
                val lapseDate = if (lifetime.unexpiringTokenCount > 0) {
                    null
                } else {
                    listOfNotNull(lifetime.latestTokenExpirationDate, lifetime.latestCodeExpirationDate).maxOrNull()
                }
                grant to listOfNotNull(lapseDate, grant.expirationDate).minOrNull()
            }.toMap()
            if (expirationDates.isNotEmpty()) logoutTokenManager.queueLogoutTokens(client, expirationDates)
        }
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
     * The update is written holding the lock over the account of [userId], which is released only when it
     * commits: a refresh or a code exchange under one of those grants either has its tokens committed before
     * the update judges which grants are live, or waits and reads what the update wrote. The logout tokens the
     * update sends are written in the same transaction, so that they leave only once it has committed.
     */
    @Transactional
    open suspend fun revokeGrantsByPasswords(
        userId: UUID,
        passwordIds: List<UUID>,
        revokedAt: LocalDateTime
    ): Int {
        if (passwordIds.isEmpty()) return 0
        val now = revokedAt.truncatedTo(STORED_PRECISION)
        return lockManager.withLock(listOf(LockKey.User(userId))) {
            grantRepository.updateRevokedAtByPasswordIdIn(
                passwordIds = passwordIds,
                revokedAt = now,
                revokedBy = GrantRevokedBy.PASSWORD_RESET.name,
                revokedById = null
            ).also { queueLogoutTokens(listOf(userId), now) }
        }.also { tokenMetrics.recordRevocations(GrantRevokedBy.PASSWORD_RESET.metricName, null, it) }
    }

    /**
     * Revoke every grant of [userId] opened for the audience identified by [audienceId] that is still live,
     * except the act-as ones, recording it as revoked at [revokedAt], and return how many there were. Why a
     * consent spares the act-as grants is `docs/design/grants.md`.
     *
     * The update is written holding the lock over the account of [userId], which is released only when it
     * commits: a refresh or a code exchange under one of those grants either has its tokens committed before
     * the update judges which grants are live, or waits and reads what the update wrote. The logout tokens the
     * update sends are written in the same transaction, so that they leave only once it has committed.
     */
    @Transactional
    open suspend fun revokeGrantsByUserAndAudience(
        userId: UUID,
        audienceId: String,
        revokedAt: LocalDateTime,
        revokedBy: GrantRevokedBy,
        revokedById: UUID?
    ): Int {
        val now = revokedAt.truncatedTo(STORED_PRECISION)
        return lockManager.withLock(listOf(LockKey.User(userId))) {
            grantRepository.updateRevokedAtByUserIdAndAudienceIdAndActorGrantIdIsNull(
                userId = userId,
                audienceId = audienceId,
                revokedAt = now,
                revokedBy = revokedBy.name,
                revokedById = revokedById
            ).also { queueLogoutTokens(listOf(userId), now) }
        }.also { tokenMetrics.recordRevocations(revokedBy.metricName, null, it) }
    }
}

/**
 * The precision a revocation's date is stored with, which every dialect keeps whole, so that the revocation reads
 * back the grants it wrote by the date it wrote.
 */
private val STORED_PRECISION = ChronoUnit.MICROS

/**
 * The moment a revocation made now is written at, as it is stored.
 */
private fun nowForRevocation(): LocalDateTime = LocalDateTime.now().truncatedTo(STORED_PRECISION)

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
