package com.sympauthy.business.claim

import com.sympauthy.business.audit.AuditCause
import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.audit.AuditUserChanges
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.user.ProvisionalAccountManager
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserManager
import com.sympauthy.business.user.UserWithIdentifierClaims
import com.sympauthy.data.claim.CollectedClaimEntity
import com.sympauthy.data.claim.CollectedClaimRepository
import com.sympauthy.data.claim.findCommittedClaimsContaining
import com.sympauthy.platform.lock.LockKey
import com.sympauthy.platform.lock.LockManager
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.toList
import java.time.LocalDateTime
import java.util.*

/**
 * Reads and writes the claims an account has had collected, restricted by neither consent nor scope.
 *
 * [ConsentAwareCollectedClaimManager] is what applies both, and what a read answering an end-user or a
 * client goes through instead; this one is for a question consent does not decide.
 */
@Singleton
open class CollectedClaimManager(
    @Inject private val claimManager: ClaimManager,
    @Inject private val userManager: UserManager,
    @Inject private val lockManager: LockManager,
    @Inject private val collectedClaimRepository: CollectedClaimRepository,
    @Inject private val collectedClaimMapper: CollectedClaimMapper,
    @Inject private val collectedClaimUpdateMapper: CollectedClaimUpdateMapper,
    @Inject private val claimValueValidator: ClaimValueValidator,
    @Inject private val claimValueMapper: ClaimValueMapper,
    @Inject private val auditManager: AuditManager
) {

    /**
     * Return the list of [CollectedClaim] collected from the user identified by [userId].
     */
    suspend fun findByUserId(userId: UUID): List<CollectedClaim> {
        return collectedClaimRepository.findByUserId(userId)
            .asSequence()
            .mapNotNull(collectedClaimMapper::toCollectedClaim)
            .toList()
    }

    /**
     * Return the list of [CollectedClaim] for the given [claims] collected from the user identified by [userId].
     */
    suspend fun findByUserIdAndClaims(userId: UUID, claims: List<EnabledClaim>): List<CollectedClaim> {
        val claimIds = claims.map { it.id }
        return collectedClaimRepository.findByUserIdAndClaimInList(userId, claimIds)
            .mapNotNull(collectedClaimMapper::toCollectedClaim)
    }

    /**
     * Return the list of [CollectedClaim] the audience identified by [audienceId] has, collected from the user
     * identified by [userId] — those restricted to that audience and those restricted to none.
     *
     * Note: this one is restricted by audience, which the reads above are not. It is what a caller acting
     * for one audience reads where consent does not apply to the question it is asking.
     */
    suspend fun findByUserIdAndAudience(userId: UUID, audienceId: String): List<CollectedClaim> {
        return findByUserIdAndClaims(
            userId = userId,
            claims = claimManager.listEnabledClaims().filter { it.belongsToAudience(audienceId) }
        )
    }

    /**
     * Return the email address collected from the user identified by [userId] where this server, or a provider it
     * trusts, has proven it, or null where none is collected or the one collected is not proven.
     */
    suspend fun findVerifiedEmailOrNull(userId: UUID): String? {
        val emailClaim = claimManager.findByIdOrNull(OpenIdConnectClaimId.EMAIL) ?: return null
        return findByUserIdAndClaims(userId, listOf(emailClaim))
            .firstOrNull { it.verified == true }
            ?.value
            ?.toString()
            ?.takeIf(String::isNotBlank)
    }

    /**
     * Return the list of [CollectedClaim] for the identifier claims collected from the user identified by [userId].
     */
    suspend fun findIdentifierByUserId(userId: UUID): List<CollectedClaim> {
        return findByUserIdAndClaims(userId, claimManager.listIdentifierClaims())
    }

    /**
     * Return the identifier claims collected from the users identified by [userIds], for all of them at once.
     */
    suspend fun listIdentifierByUserIds(userIds: List<UUID>): List<CollectedClaim> {
        if (userIds.isEmpty()) {
            return emptyList()
        }
        val claimIds = claimManager.listIdentifierClaims().map(Claim::id)
        if (claimIds.isEmpty()) {
            return emptyList()
        }
        return collectedClaimRepository.findByUserIdInListAndClaimInList(userIds, claimIds)
            .mapNotNull(collectedClaimMapper::toCollectedClaim)
    }

    /**
     * The accounts holding an identifier claim whose value holds [text], ignoring case, each once. An account a flow
     * is still signing up holds none yet.
     */
    suspend fun listUserIdsByIdentifierContaining(text: String): List<UUID> = collectedClaimRepository
        .findCommittedClaimsContaining(claimManager.listIdentifierClaims().map(Claim::id), text)
        .map(CollectedClaimEntity::userId)
        .distinct()

    /**
     * The accounts [userIds] name, with their identifier claims, keyed by identifier.
     *
     * Two queries whatever the number of identifiers. [UserManager.listByIds] answers **committed accounts
     * only** (see [com.sympauthy.data.SessionScoped]), so an identifier naming an account a flow is still
     * signing up is absent from the result, as one naming no account is.
     */
    suspend fun listUsersWithIdentifierClaims(userIds: List<UUID>): Map<UUID, UserWithIdentifierClaims> {
        if (userIds.isEmpty()) return emptyMap()
        val users = userManager.listByIds(userIds.distinct())
        if (users.isEmpty()) return emptyMap()

        val claimsByUserId = listIdentifierByUserIds(users.map(User::id)).groupBy(CollectedClaim::userId)

        return users.associate { user ->
            user.id to UserWithIdentifierClaims(
                user = user,
                identifierClaims = claimsByUserId[user.id] ?: emptyList()
            )
        }
    }

    /**
     * The account [userId] names, with its identifier claims, or null where it names none — including an account
     * a flow is still signing up, for the reason [listUsersWithIdentifierClaims] leaves one out.
     */
    suspend fun findUserWithIdentifierClaimsOrNull(userId: UUID): UserWithIdentifierClaims? =
        listUsersWithIdentifierClaims(listOf(userId))[userId]

    /**
     * Update the claims collected for the [user] and return all the claims collected for the user.
     * All [updates] will be applied without any scope restriction.
     *
     * Throws the `user.claims.identifier_taken` of [applyUpdates] under the same conditions.
     *
     * For consent-restricted updates, use [ConsentAwareCollectedClaimManager] instead.
     */
    suspend fun update(
        user: User,
        updates: List<CollectedClaimUpdate>
    ): List<CollectedClaim> {
        return applyUpdates(user, updates)
    }

    /**
     * Update the claims collected for the [user] and return all the claims collected for the user
     * (including one previously collected but not updated by the call to this method).
     *
     * Throws a non-recoverable [BusinessException] `user.claims.identifier_taken` when one of the
     * [applicableUpdates] would give a **committed** [user] an identifier value another committed account
     * already holds. No constraint expresses that uniqueness, so a write to a committed account that goes
     * around this method is one nothing below refuses; the rule is `docs/design/identifier-claims.md`'s.
     *
     * **A write to a provisional account is checked by nothing here, deliberately.** Its identifier is not
     * one yet, and the collision is settled under the same key by [ProvisionalAccountManager.promote] — see
     * `docs/design/provisional-user.md`. Checking here would answer a question that account is not yet
     * asking, and would add a second `withLock` to transactions that already hold one.
     *
     * **The check is serialised by the values being written**, held over the check and the writes both, and
     * the competitor it has to exclude is whichever of the promotion and another write commits first. The
     * keys name the folded value, which is what both sides compare on. See [LockKey.IdentifierValue].
     *
     * The rows it deletes, updates and creates commit together, so a write refused halfway through leaves
     * the [user]'s claims as they were rather than some of them changed. The same commit is what releases
     * the lock: released any earlier, a competitor checking the same value would find it free and write it
     * before the rows holding it were visible.
     *
     * A write to a committed [user] that changes a value is recorded as an Update made by [cause], in the same
     * transaction; a caller passing no [cause] records nothing, and neither does a write leaving every value as it
     * was. A provisional account is recorded once its sign-up completes.
     */
    @Transactional
    open suspend fun applyUpdates(
        user: User,
        applicableUpdates: List<CollectedClaimUpdate>,
        cause: AuditCause? = null
    ): List<CollectedClaim> {
        if (user.sessionId != null) {
            return writeUpdates(user, applicableUpdates, null)
        }
        val identifierValues = getIdentifierFoldedValuesIn(applicableUpdates)
        if (identifierValues.isEmpty()) {
            return writeUpdates(user, applicableUpdates, cause)
        }
        val keys = identifierValues.values.map(LockKey::IdentifierValue)
        return lockManager.withLock(keys) {
            checkIdentifierValuesFree(user, identifierValues)
            writeUpdates(user, applicableUpdates, cause)
        }
    }

    /**
     * The identifier claim values [updates] would write, by the claim writing them, folded the way
     * `collected_claims` compares them. An update clearing a claim is not one: it takes no value from
     * anybody.
     *
     * Public because it is the one spelling of that map: asking whether these values are taken means asking
     * in the spelling the rows compare on, and writing it out again elsewhere is a second definition of
     * which updates count and how their values are folded, with the two to be changed together. It answers
     * for an update, whose value the validator already cleaned, by folding exactly what the write will
     * fold; a caller holding a value that has not been through the validator asks [getFoldedValueOf],
     * which cleans it first and answers the same spelling.
     */
    fun getIdentifierFoldedValuesIn(updates: List<CollectedClaimUpdate>): Map<String, String> {
        val identifierClaims = claimManager.listIdentifierClaims().toSet()
        if (identifierClaims.isEmpty()) {
            return emptyMap()
        }
        return updates
            .filter { it.claim in identifierClaims }
            .mapNotNull { update ->
                collectedClaimUpdateMapper.toFoldedValue(update.value)?.let { update.claim.id to it }
            }
            .toMap()
    }

    /**
     * The folded value [claim] compares [value] under, or null where [claim] could hold no such value at
     * all. It answers equality under folding and nothing else.
     *
     * Cleaning and then folding is one step, and this is where it is written for a caller holding a value
     * rather than a row: a caller that folded without cleaning would ask for a spelling no write ever
     * produced, and one that cleaned under a claim other than the one it is looking under would ask a
     * number claim for what a string claim made of the value. Answering null for a value the claim would
     * refuse is the right answer rather than a failure — no row of that claim holds one either.
     *
     * It agrees with what the write folds before hashing it into
     * [CollectedClaimEntity.foldedEqualityHash]; the two spell one rule and change together.
     */
    fun getFoldedValueOf(claim: EnabledClaim, value: Any): String? {
        return claimValueValidator.cleanValueForClaimOrNull(claim, value)
            ?.let(claimValueMapper::toFoldedValue)
    }

    /**
     * Whether [value] and [otherValue] are one value under [claim]: both fold to the same value under it, as
     * [getFoldedValueOf] folds them. A value [claim] could hold none of is one value with nothing.
     */
    fun areOneValue(claim: EnabledClaim, value: Any, otherValue: Any): Boolean {
        val folded = getFoldedValueOf(claim, value) ?: return false
        return folded == getFoldedValueOf(claim, otherValue)
    }

    /**
     * [value] cleaned as the identifier claim identified by [claimId] stores it, or null where that claim is not an
     * identifier claim, or could hold no such value.
     */
    fun getIdentifierCleanedValueOrNull(claimId: String, value: Any): String? {
        val claim = claimManager.listIdentifierClaims().firstOrNull { it.id == claimId } ?: return null
        return claimValueValidator.cleanValueForClaimOrNull(claim, value)?.toString()
    }

    /**
     * The folded value each configured identifier claim compares [value] under, by the claim comparing it.
     * A claim that could hold no such value at all is absent rather than present with nothing.
     *
     * This is how one typed value is offered to the whole set: each claim is asked in the spelling it
     * would have folded the value to, because a claim only matches a row that went through its own
     * cleaning first.
     */
    fun getIdentifierFoldedValuesOf(value: Any): Map<String, String> {
        return claimManager.listIdentifierClaims().mapNotNull { claim ->
            getFoldedValueOf(claim, value)?.let { claim.id to it }
        }.toMap()
    }

    /**
     * Throw `user.claims.identifier_taken`, naming the claim that lost, when a committed row already holds
     * one of the [identifierValues] — [UserManager.findTakenIdentifierOrNull] is the rule, including
     * why a row [user] already holds is never one of them, under whichever identifier claim it sits.
     *
     * It answers what is committed *now*, which is only worth asking under the lock its caller holds over
     * those values.
     */
    private suspend fun checkIdentifierValuesFree(user: User, identifierValues: Map<String, String>) {
        val claimIds = claimManager.listIdentifierClaims().map(Claim::id)
        val taken = userManager.findTakenIdentifierOrNull(user.id, claimIds, identifierValues) ?: return
        throw businessExceptionOf(
            detailsId = "user.claims.identifier_taken",
            descriptionId = "description.user.claims.identifier_taken",
            "claim" to taken.claimId,
            "userId" to "${taken.userId}"
        )
    }

    internal suspend fun writeUpdates(
        user: User,
        applicableUpdates: List<CollectedClaimUpdate>,
        cause: AuditCause?
    ): List<CollectedClaim> = coroutineScope {
        val collectionDate = LocalDateTime.now()
        val existingEntityByClaimMap = collectedClaimRepository.findByUserId(user.id)
            .associateBy { it.claim }
            .toMutableMap()

        val deferredDeletedEntities = async {
            deleteExistingClaimsUpdatedToNull(existingEntityByClaimMap, applicableUpdates)
        }
        val deferredCreatedEntities = async {
            createMissingClaims(user, existingEntityByClaimMap, applicableUpdates, collectionDate)
        }
        val updatedEntities = updateExistingClaims(existingEntityByClaimMap, applicableUpdates, collectionDate)

        val deletedEntities = deferredDeletedEntities.await()
        val updatedAndDeletedClaims = (updatedEntities + deletedEntities)
            .map(CollectedClaimEntity::claim)
            .toSet()
        val nonUpdatedOrDeletedEntities = existingEntityByClaimMap.values
            .filter { !updatedAndDeletedClaims.contains(it.claim) }
        val createdEntities = deferredCreatedEntities.await()

        if (cause != null) {
            // A row created or deleted holding no value changed nothing anybody reads: the claim had none before and
            // has none after. An update is written only where the value differs.
            val changedClaims = (createdEntities.filter { it.value != null } + updatedEntities +
                deletedEntities.filter { it.value != null })
                .map(CollectedClaimEntity::claim)
                .distinct()
                .sorted()
            auditManager.recordUserUpdated(user.id, AuditUserChanges(claimsChanged = changedClaims), cause)
        }

        (createdEntities + updatedEntities + nonUpdatedOrDeletedEntities)
            .mapNotNull(collectedClaimMapper::toCollectedClaim)
    }

    internal suspend fun deleteExistingClaimsUpdatedToNull(
        existingEntityByClaimMap: Map<String, CollectedClaimEntity>,
        applicableUpdates: List<CollectedClaimUpdate>
    ): List<CollectedClaimEntity> {
        val entitiesToDelete = applicableUpdates
            .filter { it.value == null }
            .mapNotNull { existingEntityByClaimMap[it.claim.id] }
        collectedClaimRepository.deleteAll(entitiesToDelete)
        return entitiesToDelete
    }

    internal suspend fun updateExistingClaims(
        existingEntityByClaimMap: Map<String, CollectedClaimEntity>,
        applicableUpdates: List<CollectedClaimUpdate>,
        collectionDate: LocalDateTime
    ): List<CollectedClaimEntity> {
        val entitiesToUpdate = applicableUpdates
            .filter { it.value != null }
            .mapNotNull { update ->
                val entity = existingEntityByClaimMap[update.claim.id]
                entity?.let { update to entity }
            }
            .mapNotNull { (update, entity) ->
                val newValue = collectedClaimUpdateMapper.toValue(update.value)
                if (newValue != entity.value) {
                    collectedClaimUpdateMapper.updateEntity(entity, update, collectionDate)
                } else null
            }
        return collectedClaimRepository.updateAll(entitiesToUpdate).toList()
    }

    internal suspend fun createMissingClaims(
        user: User,
        existingEntityByClaimMap: Map<String, CollectedClaimEntity>,
        applicableUpdates: List<CollectedClaimUpdate>,
        collectionDate: LocalDateTime
    ): List<CollectedClaimEntity> {
        val entitiesToCreate = applicableUpdates
            .filter { it.value != null }
            .filter { existingEntityByClaimMap[it.claim.id] == null }
            .map {
                collectedClaimUpdateMapper.toEntity(user.id, user.sessionId, it, collectionDate)
            }
        return collectedClaimRepository.saveAll(entitiesToCreate).toList()
    }

    /**
     * Mark the [claims] collected from the [user] verified where each still holds [value], and return whether one
     * did.
     *
     * [value] is the one a code reached. A claim written since holds a value nothing proved, and is left
     * unverified, as `docs/design/claims.md` has a verification be the value's.
     *
     * The claims of a committed [user] it marks are recorded as an Update its person made, in the same transaction,
     * so neither the marks nor the event recording them is kept without the other. A provisional account is
     * recorded once its sign-up completes.
     */
    @Transactional
    open suspend fun markClaimsVerified(
        user: User,
        claims: List<EnabledClaim>,
        value: String
    ): Boolean {
        val verificationDate = LocalDateTime.now()
        // !! because a value that is not null never writes as null.
        val storedValue = claimValueMapper.toEntity(value)!!
        val verifiedClaims = claims.map(Claim::id).filter {
            collectedClaimRepository.updateClaimsToVerified(
                userId = user.id,
                claim = it,
                value = storedValue,
                verificationDate = verificationDate
            ) > 0
        }
        if (user.sessionId == null) {
            auditManager.recordUserUpdated(
                userId = user.id,
                changes = AuditUserChanges(claimsValidated = verifiedClaims.distinct().sorted()),
                cause = AuditCause.Person(user.id)
            )
        }
        return verifiedClaims.isNotEmpty()
    }
}
