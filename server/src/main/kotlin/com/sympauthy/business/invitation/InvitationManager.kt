package com.sympauthy.business.invitation

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.claim.ClaimAclTokenDoors
import com.sympauthy.business.claim.ClaimManager
import com.sympauthy.business.claim.ClaimValueValidator
import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.claim.CollectedClaimUpdate
import com.sympauthy.business.claim.EnabledClaim
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserManager
import com.sympauthy.config.advanced.AdvancedConfig
import com.sympauthy.config.advanced.InvitationAdvancedConfig
import com.sympauthy.config.advanced.orThrow
import com.sympauthy.data.invitation.InvitationEntity
import com.sympauthy.data.invitation.InvitationRepository
import com.sympauthy.platform.log.loggerForClass
import io.micronaut.http.HttpStatus.BAD_REQUEST
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.flow.toList
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.*

/**
 * Manager for creating, looking up, consuming, and revoking invitations.
 *
 * Invitation tokens are stored as scrypt hashes with a SHA-256 lookup hash for O(1) retrieval.
 * Raw tokens are returned only once at creation time and never stored in plaintext.
 */
@Singleton
open class InvitationManager(
    @Inject private val claimManager: ClaimManager,
    @Inject private val claimValueValidator: ClaimValueValidator,
    @Inject private val collectedClaimManager: CollectedClaimManager,
    @Inject private val userManager: UserManager,
    @Inject private val invitationRepository: InvitationRepository,
    @Inject private val invitationHashGenerator: InvitationHashGenerator,
    @Inject private val invitationTokenGenerator: InvitationTokenGenerator,
    @Inject private val invitationMapper: InvitationMapper,
    @Inject private val uncheckedAdvancedConfig: AdvancedConfig,
    @Inject private val auditManager: AuditManager
) {

    private val logger = loggerForClass()

    private val invitationConfig: InvitationAdvancedConfig
        get() = uncheckedAdvancedConfig.orThrow().invitationConfig

    /**
     * Create a new invitation. Returns the [Invitation] model and the raw base64url-encoded token.
     * The raw token is only available at creation time.
     *
     * [doors] are the ones the client's token comes through when the invitation comes from the client API, and
     * the pre-assigned [claims] are checked against their client write door. The admin API and the bootstrap
     * pass null, which means no ACL check at all rather than a client holding no scope.
     *
     * [audience] is the audience the invitation is for, and the pre-assigned [claims] are held to it whoever
     * is creating it — see [validateAndCleanClaims]. Throws a recoverable `invitation.disabled` where [audience]
     * does not enable invitations, before anything else is checked. [lockedClaims] names those of [claims] the
     * invitation locks, and is checked by [validateLockedClaims] once [claims] are. [expiresAt] is resolved by
     * [resolveExpiresAt], which refuses one that is not in the future.
     *
     * The invitation and the Entity Management / Create recording it commit together, so neither is kept without
     * the other. The token is hashed inside that transaction: an invitation is created rarely, and a connection
     * held through one hash costs less than a write of the invitation that outlives its record.
     */
    @Transactional
    open suspend fun createInvitation(
        audience: Audience,
        claims: Map<String, String>?,
        lockedClaims: List<String>?,
        note: String?,
        expiresAt: LocalDateTime?,
        createdBy: InvitationActor,
        doors: ClaimAclTokenDoors? = null
    ): Pair<Invitation, String> {
        checkInvitationEnabled(audience)
        val validatedClaims = validateAndCleanClaims(claims, audience.id, doors)
        val validatedLockedClaims = validateLockedClaims(lockedClaims, validatedClaims)

        val config = invitationConfig
        // Truncated to what the column stores, so the invitation this answers is the one a later read answers.
        val now = LocalDateTime.now().truncatedTo(ChronoUnit.MICROS)

        val resolvedExpiresAt = resolveExpiresAt(now, expiresAt, config)

        val tokenBytes = invitationTokenGenerator.generate(config.tokenLengthInBytes)
        val encodedToken = invitationTokenGenerator.encode(tokenBytes)
        val tokenPrefix = invitationTokenGenerator.extractPrefix(encodedToken)
        val lookupHash = invitationHashGenerator.computeLookupHash(tokenBytes)
        val salt = invitationTokenGenerator.generate(config.hashConfig.saltLengthInBytes)
        val hashedToken = invitationHashGenerator.hash(tokenBytes, salt)

        val entity = InvitationEntity(
            audienceId = audience.id,
            tokenLookupHash = lookupHash,
            hashedToken = hashedToken,
            salt = salt,
            tokenPrefix = tokenPrefix,
            claims = validatedClaims,
            lockedClaims = validatedLockedClaims.toTypedArray(),
            note = note,
            status = InvitationStatus.PENDING.name,
            createdBy = createdBy.kind.name,
            createdById = createdBy.id,
            createdAt = now,
            expiresAt = resolvedExpiresAt,
        )
        val invitation = invitationMapper.toInvitation(invitationRepository.save(entity))
        auditManager.recordInvitationCreated(invitation.id, createdBy.toAuditCause())
        return invitation to encodedToken
    }

    /**
     * Validate that all claim keys in the map correspond to existing enabled claims, that each is one
     * [audienceId] has, and that the values are valid for the claim type.
     *
     * The audience is asked of every caller, the admin API and the bootstrap included, and it is asked
     * whatever [doors] say. Why is `docs/design/claims.md`.
     *
     * When [doors] are provided (client API), additionally checks that the client's write door of each
     * claim other than an identifier claim is open through them. No person consented to anything for an account
     * not yet created, so the doors are built in a context carrying no consented scope. When null (admin API,
     * bootstrap), no ACL check is performed.
     *
     * An identifier claim is pre-assigned whatever [doors] open: an invitation's values reach only the account its
     * own sign-up creates, so the value is one the person redeeming it could have typed themselves. Why is
     * `docs/design/claims.md`.
     *
     * Returns a new map with cleaned values.
     */
    internal fun validateAndCleanClaims(
        claims: Map<String, String>?,
        audienceId: String,
        doors: ClaimAclTokenDoors?
    ): Map<String, String>? {
        if (claims.isNullOrEmpty()) return claims
        return claims.mapValues { (claimId, value) ->
            val claim = claimManager.findByIdOrNull(claimId)
            if (claim == null) {
                throw recoverableBusinessExceptionOf(
                    detailsId = "invitation.unknown_claim",
                    descriptionId = "description.invitation.unknown_claim",
                    "claim" to claimId
                )
            }
            if (!claim.belongsToAudience(audienceId)) {
                throw recoverableBusinessExceptionOf(
                    detailsId = "invitation.claim_of_another_audience",
                    descriptionId = "description.invitation.claim_of_another_audience",
                    "claim" to claimId,
                    "audience" to audienceId
                )
            }
            if (doors != null && claim !in claimManager.listIdentifierClaims() && !doors.canBeWrittenByClient(claim)) {
                throw recoverableBusinessExceptionOf(
                    detailsId = "invitation.claim_not_writable",
                    descriptionId = "description.invitation.claim_not_writable",
                    "claim" to claimId
                )
            }
            val cleaned = claimValueValidator.validateAndCleanValueForClaim(claim, value)
            cleaned.orElse(null)?.toString() ?: value
        }
    }

    /**
     * The [lockedClaims] without repetition, each checked to be a claim [claims] pre-assigns a value to.
     *
     * Throws a recoverable `invitation.locked_claim_not_assigned` where one names a claim absent from [claims],
     * or present there with a blank value: a lock holds the person to the value the invitation carries, and
     * there is none to hold them to. [claims] are the ones [validateAndCleanClaims] answered, so a claim the
     * creator may not pre-assign is refused there before it can be locked here.
     */
    internal fun validateLockedClaims(
        lockedClaims: List<String>?,
        claims: Map<String, String>?
    ): List<String> {
        if (lockedClaims.isNullOrEmpty()) return emptyList()
        lockedClaims.firstOrNull { claims?.get(it).isNullOrBlank() }?.let {
            throw recoverableBusinessExceptionOf(
                detailsId = "invitation.locked_claim_not_assigned",
                descriptionId = "description.invitation.locked_claim_not_assigned",
                "claim" to it
            )
        }
        return lockedClaims.distinct()
    }

    /**
     * The date and time an invitation created at [now] expires at: `default-expiration` from [now] where
     * [requestedExpiresAt] is null, and otherwise [requestedExpiresAt], brought back to `max-expiration` from
     * [now] where it is later. A requested one is truncated to microseconds, the precision the column stores.
     *
     * Throws a recoverable `invitation.expires_at.past` where [requestedExpiresAt] is not after [now]. Such an
     * invitation would be created already expired, its token refused by every flow it is sent to.
     */
    internal fun resolveExpiresAt(
        now: LocalDateTime,
        requestedExpiresAt: LocalDateTime?,
        config: InvitationAdvancedConfig
    ): LocalDateTime {
        if (requestedExpiresAt == null) {
            return now.plus(config.defaultExpiration)
        }
        if (!requestedExpiresAt.isAfter(now)) {
            throw recoverableBusinessExceptionOf(
                detailsId = "invitation.expires_at.past",
                descriptionId = "description.invitation.expires_at.past",
                "expiresAt" to requestedExpiresAt.toString()
            )
        }
        val maxExpiresAt = now.plus(config.maxExpiration)
        return minOf(requestedExpiresAt, maxExpiresAt).truncatedTo(ChronoUnit.MICROS)
    }

    suspend fun findByIdOrNull(id: UUID): Invitation? {
        return invitationRepository.findById(id)
            ?.let(invitationMapper::toInvitation)
    }

    suspend fun findById(id: UUID): Invitation {
        return findByIdOrNull(id) ?: throw businessExceptionOf(
            detailsId = "invitation.not_found",
            values = arrayOf("id" to id.toString())
        )
    }

    suspend fun findAll(): List<Invitation> {
        return invitationRepository.findAll().toList()
            .map(invitationMapper::toInvitation)
    }

    suspend fun findByAudienceId(audienceId: String): List<Invitation> {
        return invitationRepository.findByAudienceId(audienceId)
            .map(invitationMapper::toInvitation)
    }

    /**
     * The invitations [createdBy] created, matched on its kind as well as its identifier: a client, an
     * administrator and a bootstrap invitation may be named by the same string.
     */
    suspend fun findByCreatedBy(createdBy: InvitationActor): List<Invitation> {
        return invitationRepository.findByCreatedByAndCreatedById(createdBy.kind.name, createdBy.id)
            .map(invitationMapper::toInvitation)
    }

    /**
     * Look up an invitation by raw token. Returns null if no matching invitation is found
     * or if the scrypt verification fails.
     */
    suspend fun findByRawTokenOrNull(rawToken: String): Invitation? {
        val tokenBytes = try {
            invitationTokenGenerator.decode(rawToken)
        } catch (_: IllegalArgumentException) {
            return null
        }
        val lookupHash = invitationHashGenerator.computeLookupHash(tokenBytes)
        val entity = invitationRepository.findByTokenLookupHash(lookupHash) ?: return null

        if (!invitationHashGenerator.verify(tokenBytes, entity.salt, entity.hashedToken)) {
            return null
        }
        return invitationMapper.toInvitation(entity)
    }

    /**
     * Check that [audience] enables invitations.
     *
     * Throws a recoverable `invitation.disabled` where it does not.
     */
    private fun checkInvitationEnabled(audience: Audience) {
        getInvitationDisabledOrNull(audience, recoverable = true)?.let { throw it }
    }

    /**
     * Return the `invitation.disabled` an invitation of [audience] is refused with where [audience] does not enable
     * invitations, carrying [recoverable], or null where it does.
     *
     * Pass `true` where the caller can send something else, and `false` where an invitation is already bound to an
     * interactive flow session: nothing the person sends on a step makes it usable again, so the session is failed
     * instead.
     *
     * The exception is built with the constructor rather than a factory because the flag is a parameter here, and
     * no factory takes it as one.
     */
    internal fun getInvitationDisabledOrNull(audience: Audience, recoverable: Boolean): BusinessException? {
        if (audience.invitationEnabled) return null
        return BusinessException(
            recoverable = recoverable,
            detailsId = "invitation.disabled",
            descriptionId = "description.invitation.disabled",
            values = mapOf("audience" to audience.id),
            recommendedStatus = BAD_REQUEST
        )
    }

    /**
     * Validate a raw invitation token for use during the authorize flow.
     * Checks that the [audience] of the client enables invitations, then that the invitation exists, is
     * pending, not expired, and is for that [audience].
     */
    suspend fun validateToken(rawToken: String, audience: Audience): Invitation {
        checkInvitationEnabled(audience)
        val invitation = findByRawTokenOrNull(rawToken)
            ?: throw recoverableBusinessExceptionOf(
                detailsId = "invitation.invalid_token",
                descriptionId = "description.invitation.invalid_token"
            )

        when (invitation.status) {
            InvitationStatus.CONSUMED -> throw recoverableBusinessExceptionOf(
                detailsId = "invitation.already_consumed",
                descriptionId = "description.invitation.already_consumed"
            )

            InvitationStatus.REVOKED -> throw recoverableBusinessExceptionOf(
                detailsId = "invitation.revoked",
                descriptionId = "description.invitation.revoked"
            )

            InvitationStatus.EXPIRED -> throw recoverableBusinessExceptionOf(
                detailsId = "invitation.expired",
                descriptionId = "description.invitation.expired"
            )

            InvitationStatus.PENDING -> { /* valid */
            }
        }

        if (invitation.audienceId != audience.id) {
            throw businessExceptionOf(
                detailsId = "invitation.audience_mismatch",
                values = arrayOf(
                    "invitationAudience" to invitation.audienceId,
                    "clientAudience" to audience.id
                )
            )
        }

        return invitation
    }

    /**
     * Apply the pre-assigned claims of the [invitation] bound to the authorize attempt to [user], identifier claims
     * included.
     *
     * [user] must be an account the flow is creating: an invitation cannot change who an existing account is, so
     * a flow resolving one applies none of its claims. `docs/design/security.md` is where that rule lives.
     *
     * Applying the claims and consuming the invitation are deliberately apart: the claims this writes are as
     * provisional as the account they land on, and [consumeInvitation] spends the invitation only when the
     * session completes, for the reason `docs/design/provisional-user.md` gives.
     *
     * The claims written are the ones [partitionClaimValues] does not propose: a proposed one is written from what
     * the person submits, on the claims step or, for an identifier claim, on the sign-up step, and a provider's
     * value stands in for a proposed identifier claim.
     */
    suspend fun applyInvitationClaims(invitation: Invitation, user: User) {
        val (writtenClaimValues, proposedClaimValues) = partitionClaimValues(invitation)
        (writtenClaimValues + proposedClaimValues).filterValues { it == null }.keys.forEach { claim ->
            logger.debug {
                "Invitation ${invitation.id} carries a value for ${claim.id} that the claim no longer " +
                    "accepts. It is left alone."
            }
        }
        val claimUpdates = writtenClaimValues.mapNotNull { (claim, value) ->
            value?.let { CollectedClaimUpdate(claim = claim, value = Optional.of(it)) }
        }
        if (claimUpdates.isNotEmpty()) {
            collectedClaimManager.update(user = user, updates = claimUpdates)
        }
    }

    /**
     * The claims the [invitation] locks, each with the value [applyInvitationClaims] writes for it.
     *
     * A lock reaches only a value the account receives: a claim whose value [applyInvitationClaims] leaves
     * alone is answered unlocked, and collected as though the invitation did not lock it.
     */
    fun getLockedClaims(invitation: Invitation): List<LockedClaim> {
        return getClaimValues(invitation, invitation.lockedClaims).mapNotNull { (claim, value) ->
            value?.let { LockedClaim(claim = claim, value = it) }
        }
    }

    /**
     * The claims the [invitation] proposes rather than writes, each with the value the person is offered for it,
     * as [isProposed] tells them apart.
     *
     * A proposal reaches only a value the account would have received: a claim whose value [applyInvitationClaims]
     * would leave alone is not proposed either.
     */
    fun getProposedClaims(invitation: Invitation): List<ProposedClaim> {
        return partitionClaimValues(invitation).second.mapNotNull { (claim, value) ->
            value?.let { ProposedClaim(claim = claim, value = it) }
        }
    }

    /**
     * The values the [invitation] pre-assigns, as [getClaimValues] answers them, split in two: first the ones
     * written onto the account, then the ones the invitation proposes instead, as [isProposed] tells them apart.
     */
    private fun partitionClaimValues(
        invitation: Invitation
    ): Pair<Map<EnabledClaim, Any?>, Map<EnabledClaim, Any?>> {
        val identifierClaims = claimManager.listIdentifierClaims().toSet()
        val (written, proposed) = getClaimValues(invitation, invitation.claims?.keys.orEmpty()).entries
            .partition { !isProposed(invitation, it.key, identifierClaims) }
        return written.associate { it.toPair() } to proposed.associate { it.toPair() }
    }

    /**
     * Whether the [invitation] proposes its value for [claim] to the person rather than writing it onto the
     * account: the [invitation] does not lock it, and it is one of the [identifierClaims], which the sign-up step
     * proposes, or the flow collects it on a scope the person consents to, which the claims step proposes.
     *
     * A value the person consents to give is theirs to confirm, and an identifier is what every audience signs
     * them in as, so either is shown to them before it is written; `docs/design/claims.md` holds the rule.
     */
    private fun isProposed(
        invitation: Invitation,
        claim: EnabledClaim,
        identifierClaims: Set<EnabledClaim>
    ): Boolean {
        return (claim in identifierClaims || claim.collectedInFlowOnConsent) && claim.id !in invitation.lockedClaims
    }

    /**
     * The value the [invitation] pre-assigns to each of [claimIds] it carries one for, cleaned as the claim
     * holds it, or null where the claim no longer accepts it.
     *
     * An invitation holds its claims as text, so the value has lost the type it was cleaned to when the
     * invitation was written. Reading it back under the claim recovers that — a `number` claim's `42` is the
     * Long again — and a row written from the text would hold a spelling no read of that claim could match.
     * A value its claim no longer accepts, because the configuration moved under the invitation, is answered
     * null rather than written wrong.
     *
     * A claim the invitation's own audience does not have is dropped rather than answered. Two things reach
     * here past [validateAndCleanClaims]: an invitation minted before that check existed, and a restriction
     * the configuration gained after the token was issued. Neither leaves anybody to refuse — the creator is
     * long gone, and the invitee is mid-sign-up answering for a value they never chose.
     */
    private fun getClaimValues(invitation: Invitation, claimIds: Collection<String>): Map<EnabledClaim, Any?> {
        val claims = invitation.claims ?: return emptyMap()
        return claimIds.mapNotNull { claimId ->
            val value = claims[claimId] ?: return@mapNotNull null
            val claim = claimManager.findByIdOrNull(claimId)
                ?.takeIf { it.belongsToAudience(invitation.audienceId) }
                ?: return@mapNotNull null
            claim to claimValueValidator.cleanValueForClaimOrNull(claim, value)
        }.toMap()
    }

    /**
     * Mark the [invitation] as consumed by the [user] and return it.
     *
     * Throws a non-recoverable [BusinessException] `invitation.already_consumed` when the invitation is no
     * longer pending, which the write checks rather than [invitation]. Two sign-ups may hold one invitation
     * at the same time — neither blocks the other while both are provisional — so this is where the first
     * of them to complete wins and the other is refused.
     * It is non-recoverable because there is no step left for the end-user to retry: every purpose has
     * resolved, and the session is completing.
     */
    suspend fun consumeInvitation(invitation: Invitation, user: User): Invitation {
        // By id though [user] is in hand: promotion is the record's state, not its identity, so it is read
        // again here rather than taken from a copy the caller may have read earlier.
        userManager.checkPromoted(user.id)
        val consumed = invitationRepository.consumeIfPending(
            id = invitation.id,
            consumedByUserId = user.id,
            consumedAt = LocalDateTime.now()
        )
        if (consumed == 0) {
            throw businessExceptionOf(
                detailsId = "invitation.already_consumed",
                descriptionId = "description.invitation.already_consumed"
            )
        }
        return findById(invitation.id)
    }

    /**
     * Revoke the [invitation] on behalf of [revokedBy] and return it.
     *
     * Throws a non-recoverable [BusinessException] `invitation.cannot_revoke` when the invitation is no longer
     * pending, expired included. The write checks that, not [invitation]: its caller read it earlier, and a
     * sign-up may have consumed it since.
     *
     * The revocation and the Entity Management / Deactivate recording it commit together, so neither is kept
     * without the other.
     */
    @Transactional
    open suspend fun revokeInvitation(invitation: Invitation, revokedBy: InvitationActor): Invitation {
        val revoked = invitationRepository.revokeIfPending(
            id = invitation.id,
            revokedAt = LocalDateTime.now(),
            revokedBy = revokedBy.kind.name,
            revokedById = revokedBy.id
        )
        if (revoked > 0) {
            auditManager.recordInvitationRevoked(invitation.id, revokedBy.toAuditCause())
        }
        val current = findById(invitation.id)
        if (revoked == 0) {
            throw businessExceptionOf(
                detailsId = "invitation.cannot_revoke",
                descriptionId = "description.invitation.cannot_revoke",
                values = arrayOf("status" to current.status.name)
            )
        }
        return current
    }
}
