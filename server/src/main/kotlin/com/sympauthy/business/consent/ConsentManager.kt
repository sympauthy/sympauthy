package com.sympauthy.business.consent

import com.sympauthy.business.audit.AuditCause
import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.client.Client
import com.sympauthy.business.grant.GrantManager
import com.sympauthy.business.grant.GrantRevokedBy
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserManager
import com.sympauthy.data.consent.ConsentEntity
import com.sympauthy.data.consent.ConsentRepository
import com.sympauthy.platform.lock.LockKey
import com.sympauthy.platform.lock.LockManager
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.time.LocalDateTime
import java.util.*

/**
 * Manages the consents a person gives during authorization flows.
 *
 * A consent records which scopes a person has consented to: for an audience, the consent its first-party clients
 * share, or for one of its third-party clients, a consent of that client's own. A person holds at most one active
 * (non-revoked) consent of each, and a consent keeps its row, and its id, while it is active: an authorization adding
 * scopes to it updates it in place.
 *
 * Revoking a consent also revokes every grant opened under it; see `docs/design/grants.md`.
 *
 * Consents only apply to user-facing flows (not client_credentials).
 */
@Singleton
open class ConsentManager(
    @Inject private val consentRepository: ConsentRepository,
    @Inject private val grantManager: GrantManager,
    @Inject private val consentMapper: ConsentMapper,
    @Inject private val userManager: UserManager,
    @Inject private val lockManager: LockManager,
    @Inject private val auditManager: AuditManager
) {

    /**
     * Save the consent [user] gave, through an authorization of [client], to [scopes], of which they accepted
     * [userConsentedScopes] on the consent page, and return the consent [client] acts under once it is saved.
     *
     * The consent saved is the one [client] acts under: its audience's where it is first-party, its own where it is
     * third-party. Different clients may ask for different scopes across separate authorizations, so the scopes are
     * merged into the active consent where there is one, and so are the ones the person accepted: a scope accepted on
     * the page stays the person's, and one consented automatically becomes theirs once they accept it.
     *
     * An active consent is updated in place, keeping its id and when it was first given, and is not written at all
     * where neither its scopes nor the ones the person gave change, so its update date and the client that prompted
     * it move only when something did. Where there is none, a new consent is inserted, holding [scopes] even when they
     * are empty: every completed authorization records the consent its client acts under.
     *
     * The promotion check, the read and the write are made under [lockConsentForUser], so no revocation lands
     * between the read and the write. The update still compares the consent's state rather than trusting the read, as
     * a backstop for a writer that forgot the lock: a consent it finds revoked keeps that revocation, and a new
     * consent is inserted in its place lending it none of its scopes.
     *
     * The scopes the consent widens to are recorded in the same transaction — those it did not hold, and those it
     * held automatically that the person accepted — and nothing where it widens to none.
     */
    @Transactional
    open suspend fun saveConsent(
        user: User,
        client: Client,
        scopes: List<String>,
        userConsentedScopes: List<String>
    ): Consent {
        return lockConsentForUser(user.id) {
            // By id though [user] is in hand: promotion is the record's state, not its identity, so it is read
            // again under the lock rather than taken from a copy the caller may have read earlier.
            userManager.checkPromoted(user.id)
            val existing = findActiveEntityOrNull(user.id, client)
            val updated = existing?.let { updateConsentOrNull(user, client, it, scopes, userConsentedScopes) }
            if (updated != null) return@lockConsentForUser updated
            val consentedScopes = (scopes + userConsentedScopes).distinct()
            auditManager.recordPrivilegesAssigned(user.id, consentedScopes)
            val now = LocalDateTime.now()
            val entity = ConsentEntity(
                userId = user.id,
                audienceId = client.audience.id,
                clientId = client.consentClientId,
                promptedByClientId = client.id,
                scopes = consentedScopes.toTypedArray(),
                userConsentedScopes = userConsentedScopes.distinct().toTypedArray(),
                consentedAt = now,
                updatedAt = now
            )
            consentMapper.toConsent(consentRepository.save(entity))
        }
    }

    /**
     * Merge [scopes] and [userConsentedScopes] into the [existing] consent of [user], and return it as it then
     * stands, or null where it was revoked since it was read.
     */
    private suspend fun updateConsentOrNull(
        user: User,
        client: Client,
        existing: ConsentEntity,
        scopes: List<String>,
        userConsentedScopes: List<String>
    ): Consent? {
        val existingConsent = consentMapper.toConsent(existing)
        val mergedScopes = (existingConsent.scopes + scopes + userConsentedScopes).distinct()
        val mergedUserConsentedScopes = (existingConsent.userConsentedScopes + userConsentedScopes).distinct()
        val widenedScopes = (mergedScopes - existingConsent.scopes.toSet()) +
            (mergedUserConsentedScopes - existingConsent.userConsentedScopes.toSet())
        if (widenedScopes.isEmpty()) return existingConsent

        val now = LocalDateTime.now()
        val updated = consentRepository.updateScopes(
            id = existingConsent.id,
            scopes = mergedScopes.toTypedArray(),
            userConsentedScopes = mergedUserConsentedScopes.toTypedArray(),
            promptedByClientId = client.id,
            updatedAt = now
        )
        if (updated == 0) return null
        auditManager.recordPrivilegesAssigned(user.id, widenedScopes.distinct())
        return existingConsent.copy(
            scopes = mergedScopes,
            userConsentedScopes = mergedUserConsentedScopes,
            promptedByClientId = client.id,
            updatedAt = now
        )
    }

    /**
     * Find the active (non-revoked) consent [client] acts under for the user identified by [userId] — its audience's
     * where it is first-party, its own where it is third-party — or null if none exists.
     */
    suspend fun findActiveConsentOrNull(userId: UUID, client: Client): Consent? {
        return findActiveEntityOrNull(userId, client)?.let(consentMapper::toConsent)
    }

    private suspend fun findActiveEntityOrNull(userId: UUID, client: Client): ConsentEntity? {
        val consentClientId = client.consentClientId
        return if (consentClientId == null) {
            consentRepository.findByUserIdAndAudienceIdAndClientIdIsNullAndRevokedAtIsNull(userId, client.audience.id)
        } else {
            consentRepository.findByUserIdAndAudienceIdAndClientIdAndRevokedAtIsNull(
                userId, client.audience.id, consentClientId
            )
        }
    }

    /**
     * Find the consent identified by [id] where it is still active, or null where it does not exist or has been
     * revoked.
     */
    suspend fun findActiveConsentByIdOrNull(id: UUID): Consent? {
        return consentRepository.findByIdAndRevokedAtIsNull(id)?.let(consentMapper::toConsent)
    }

    /**
     * Find the consent identified by [id] where the user identified by [userId] holds it and it is still active, or
     * null otherwise.
     */
    suspend fun findActiveConsentOfUserOrNull(userId: UUID, id: UUID): Consent? {
        return consentRepository.findByIdAndUserIdAndRevokedAtIsNull(id, userId)?.let(consentMapper::toConsent)
    }

    /**
     * Find all active (non-revoked) consents for the given [userId], of both kinds.
     */
    suspend fun findActiveConsentsByUser(userId: UUID): List<Consent> {
        return consentRepository.findByUserIdAndRevokedAtIsNull(userId)
            .map(consentMapper::toConsent)
    }

    /**
     * List the identifiers of the clients that prompted the active consents, whether the configuration still
     * declares them or not.
     */
    suspend fun listPromptedByClientIds(): List<String> = consentRepository.findDistinctPromptedByClientIdsOfActive()

    /**
     * Find all active (non-revoked) consents the first-party clients of the audience identified by [audienceId]
     * share. A consent given to one of its third-party clients is not among them.
     */
    suspend fun findActiveConsentsByAudience(audienceId: String): List<Consent> {
        return consentRepository.findByAudienceIdAndClientIdIsNullAndRevokedAtIsNull(audienceId)
            .map(consentMapper::toConsent)
    }

    /**
     * List one page of the active (non-revoked) consents [client] acts under, oldest first: its audience's where it
     * is first-party, its own where it is third-party.
     *
     * When a [providerId] is given, only the consents of users linked to that provider are returned, and a
     * [subject] narrows that further to the single account bearing it. A [subject] without a [providerId] is
     * meaningless and is ignored; the caller is expected to have refused the combination already.
     *
     * The order is by the date a consent was first given, which [saveConsent] never rewrites, and is total, so two
     * calls agree on a snapshot.
     */
    suspend fun listActiveConsentsByClient(
        client: Client,
        providerId: String?,
        subject: String?,
        page: Int,
        size: Int
    ): List<Consent> {
        val offset = page * size
        val audienceId = client.audience.id
        val consentClientId = client.consentClientId
        val entities = if (consentClientId == null) {
            if (providerId == null) {
                consentRepository.findActiveByAudienceIdAndClientIdIsNull(audienceId, size, offset)
            } else {
                consentRepository.findActiveByAudienceIdAndClientIdIsNullAndProvider(
                    audienceId, providerId, subject, size, offset
                )
            }
        } else {
            if (providerId == null) {
                consentRepository.findActiveByAudienceIdAndClientId(audienceId, consentClientId, size, offset)
            } else {
                consentRepository.findActiveByAudienceIdAndClientIdAndProvider(
                    audienceId, consentClientId, providerId, subject, size, offset
                )
            }
        }
        return entities.map(consentMapper::toConsent)
    }

    /**
     * Count the active (non-revoked) consents [client] acts under, under the same [providerId] and [subject] filter
     * [listActiveConsentsByClient] applies.
     */
    suspend fun countActiveConsentsByClient(
        client: Client,
        providerId: String?,
        subject: String?
    ): Int {
        val audienceId = client.audience.id
        val consentClientId = client.consentClientId
        val count = if (consentClientId == null) {
            if (providerId == null) {
                consentRepository.countActiveByAudienceIdAndClientIdIsNull(audienceId)
            } else {
                consentRepository.countActiveByAudienceIdAndClientIdIsNullAndProvider(audienceId, providerId, subject)
            }
        } else {
            if (providerId == null) {
                consentRepository.countActiveByAudienceIdAndClientId(audienceId, consentClientId)
            } else {
                consentRepository.countActiveByAudienceIdAndClientIdAndProvider(
                    audienceId, consentClientId, providerId, subject
                )
            }
        }
        return count.toInt()
    }

    /**
     * Revoke the given [consent], and every grant of its user opened under it.
     *
     * A grant rests on the consent it was opened under, so revoking an audience's consent leaves standing the grants
     * its third-party clients opened under consents of their own, and an act-as grant rests on none; see
     * `docs/design/grants.md`.
     *
     * Both are written under [lockConsentForUser], with the Remove Privileges recording the revocation, and commit
     * together, so a failure revoking the grants leaves
     * the consent in service rather than revoked with its grants still live — which a second attempt could not
     * repair, since it finds the consent already revoked and revokes no grant.
     *
     * The consent is read again under the lock rather than taken from [consent]: an authorization may have added
     * scopes to it in place since the caller read it, and the Remove Privileges names every scope the revocation takes
     * away. A consent revoked since the caller read it is left as its first revocation recorded it, and its grants
     * to the revocation that took it out of service.
     */
    @Transactional
    open suspend fun revokeConsent(
        consent: Consent,
        revokedBy: ConsentRevokedBy,
        revokedById: UUID
    ) {
        lockConsentForUser(consent.userId) {
            val current = consentRepository.findByIdAndRevokedAtIsNull(consent.id)
                ?.let(consentMapper::toConsent)
                ?: return@lockConsentForUser
            val now = LocalDateTime.now()
            val updatedCount = consentRepository.updateRevokedAt(
                id = consent.id,
                revokedAt = now,
                revokedBy = revokedBy.name,
                revokedById = revokedById
            )
            if (updatedCount > 0) {
                val revoker = when (revokedBy) {
                    ConsentRevokedBy.ADMIN -> AuditCause.Administrator(revokedById)
                    ConsentRevokedBy.USER -> AuditCause.Person(revokedById)
                }
                auditManager.recordPrivilegesRemoved(
                    userId = consent.userId,
                    scopes = current.scopes,
                    cause = revoker
                )
                grantManager.revokeGrantsByConsent(
                    userId = consent.userId,
                    consentId = consent.id,
                    revokedAt = now,
                    revokedBy = GrantRevokedBy.CONSENT_REVOKED,
                    revokedById = revokedById,
                    revoker = revoker
                )
            }
        }
    }

    /**
     * Run [block] holding the lock every writer of the consents of [userId] takes, and answer what it answered.
     *
     * One active consent per user and audience, and per user and third-party client, is held by this lock on every
     * dialect, and the partial unique indexes PostgreSQL carries over them are a backstop behind it
     * (`docs/standards/locking-standard.md`). Without it, the first two authorizations under one consent completing
     * at once each find none and each insert one: H2 is left with two active consents, and PostgreSQL rolls the
     * second completion back on the index. Two updating one consent at once would each write the scopes it read
     * merged with its own, and the second would drop what the first added.
     *
     * The key is the account, [LockKey.User], rather than the user and the audience, for three reasons:
     * - Revoking a consent also revokes the grants resting on it, and a refresh, a code exchange and a revocation
     *   of grants are ordered against each other by the account's key. A consent key would have to be named
     *   beside that one in the same call.
     * - Saving a consent runs in the completion transaction, after a sign-up's promotion may have taken its
     *   locks, and a transaction takes one set of keys. A promotion taking any names the account it promotes,
     *   so the consent is covered without the promotion having to know the audience the consent is for.
     * - Keys hash into a fixed number of stripes and already share rows, so the narrower key would mostly
     *   spare a person's own operations from waiting on each other for a few milliseconds.
     *
     * The lock is held until the caller's transaction ends, so a completion that saves a consent and then opens
     * a grant under it is ordered against a revocation as a whole: the revocation waits for both and revokes
     * both.
     */
    internal suspend fun <T> lockConsentForUser(userId: UUID, block: suspend () -> T): T =
        lockManager.withLock(listOf(LockKey.User(userId)), block)
}
