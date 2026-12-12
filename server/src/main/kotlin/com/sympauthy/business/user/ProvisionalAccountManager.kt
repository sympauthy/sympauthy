package com.sympauthy.business.user

import com.sympauthy.business.audit.AuditAuthFactor
import com.sympauthy.business.audit.AuditCause
import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.audit.AuditUserChanges
import com.sympauthy.business.claim.Claim
import com.sympauthy.business.claim.ClaimManager
import com.sympauthy.business.claim.ClaimValueMapper
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.mfa.PasskeyMapper
import com.sympauthy.business.mfa.credentialType
import com.sympauthy.business.provider.ProviderUserInfoMapper
import com.sympauthy.business.provider.RawProviderClaims
import com.sympauthy.business.sharedsignals.CredentialType
import com.sympauthy.data.claim.CollectedClaimRepository
import com.sympauthy.data.mfa.PasskeyRepository
import com.sympauthy.data.mfa.TotpEnrollmentRepository
import com.sympauthy.data.password.PasswordRepository
import com.sympauthy.data.provider.ProviderUserInfoRepository
import com.sympauthy.data.user.UserEntity
import com.sympauthy.data.user.UserRepository
import com.sympauthy.data.validationcode.ValidationCodeRepository
import com.sympauthy.platform.lock.LeasedJob.CLEAN_ABANDONED_ACCOUNTS
import com.sympauthy.platform.lock.LockKey
import com.sympauthy.platform.lock.LockManager
import com.sympauthy.platform.telemetry.JobMetrics
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.*

/**
 * Manager owning the ends of a provisional account's life: the moment one an interactive flow session
 * signed up becomes an account like any other, the moment the session signing one up goes back past its sign-up,
 * and the moment one no session will ever finish is removed.
 *
 * A sign-up spans many requests, so its rows are written against the session that created them and are
 * invisible to every reader that could hand them out (see [com.sympauthy.data.SessionScoped]).
 * [promote] is the one write that ends that: it re-checks the uniqueness the sign-up could only check
 * against committed rows, then clears the session id across every table the account owns. [discard] and
 * [deleteAbandoned] are the other endings, and between them a sign-up is all-or-nothing.
 *
 * It reads the repositories directly rather than through the managers that own them: promoting and
 * collecting are one statement per table over a column no domain concept names, and a pass-through on each
 * of those managers would say less than the list here does.
 */
@Singleton
open class ProvisionalAccountManager(
    @Inject private val claimManager: ClaimManager,
    @Inject private val claimValueMapper: ClaimValueMapper,
    @Inject private val userManager: UserManager,
    @Inject private val lockManager: LockManager,
    @Inject private val userRepository: UserRepository,
    @Inject private val passwordRepository: PasswordRepository,
    @Inject private val collectedClaimRepository: CollectedClaimRepository,
    @Inject private val providerUserInfoRepository: ProviderUserInfoRepository,
    @Inject private val totpEnrollmentRepository: TotpEnrollmentRepository,
    @Inject private val passkeyRepository: PasskeyRepository,
    @Inject private val passkeyMapper: PasskeyMapper,
    @Inject private val validationCodeRepository: ValidationCodeRepository,
    @Inject private val providerUserInfoMapper: ProviderUserInfoMapper,
    @Inject private val auditManager: AuditManager,
    @Inject private val jobMetrics: JobMetrics
) {

    /**
     * Promote the account the interactive flow [session] signed up, making it and every row it owns
     * permanent. Does nothing when that session holds no user, or signed no account up — a sign-in has
     * nothing provisional to promote.
     *
     * Throws a non-recoverable [BusinessException] when another account has taken one of this one's
     * identifiers in the meantime: `user.promote.identifier_taken` for a claim, and
     * `user.promote.provider_subject_taken` for a third-party identity. This is where the first of two
     * sign-ups holding one identifier to complete wins, as `docs/design/provisional-user.md` has it.
     *
     * **The checks are serialised by the identities this account is about to take**, held over the checks
     * and the writes both. See [LockKey].
     *
     * The keys come from a read taken before the lock, because the lock has to name them. What that read
     * cannot miss is another promotion, which is what the keys are for; what it may miss is [deleteAbandoned]
     * collecting this account, and that ends in the rollback below rather than in a promotion of nothing —
     * every write here re-asserts the session id, and the completion write finds no session to mark. They
     * are named in one call because a second one in that transaction is refused.
     *
     * The account's own [LockKey.User] is named beside them whenever there are any, and an account holding no
     * identity takes nothing; `docs/design/provisional-user.md` is why.
     *
     * The account is recorded as created, with what its sign-up gave it, under the same locks.
     *
     * The whole of it — the checks, the five writes and the events — belongs to the caller's transaction, so an account
     * either becomes real in full or stays provisional and is collected, and the locks are held until that
     * transaction ends. What the caller does under them stays database work for that reason. See
     * [com.sympauthy.business.flow.InteractiveFlowEngine].
     */
    @Transactional
    open suspend fun promote(session: OnGoingInteractiveFlowSession) {
        val sessionId = session.id
        val userId = session.userId ?: return
        userRepository.findByIdAndSessionId(userId, sessionId) ?: return

        val claimIds = claimManager.listIdentifierClaims().map(Claim::id)
        val identifierValues = identifierValuesOf(userId, claimIds)
        val providerUserInfos = providerUserInfoRepository.findByUserId(userId)
        val links = providerUserInfos.map { ProvisionalLink(providerId = it.id.providerId, subject = it.subject) }

        lockManager.withLock(keysOver(userId, identifierValues.values.toList(), links)) {
            checkIdentifierClaimsStillFree(userId, claimIds, identifierValues)
            checkProviderSubjectsStillFree(links)

            // The satellites before the account itself, so no window exposes an account whose rows are still
            // hidden. Nothing enforces the order — session_id carries no foreign key — but a reader that saw
            // the account first would read it without the claims that identify it.
            passwordRepository.clearSessionId(userId, sessionId)
            collectedClaimRepository.clearSessionId(userId, sessionId)
            providerUserInfoRepository.clearSessionId(userId, sessionId)
            totpEnrollmentRepository.clearSessionId(userId, sessionId)
            passkeyRepository.clearSessionId(userId, sessionId)
            userRepository.clearSessionId(userId, sessionId)
            recordSignUp(
                userId = userId,
                providerClaims = providerUserInfos.map(providerUserInfoMapper::toRawProviderUserInfo),
                linkedProviderId = links.firstOrNull()?.providerId
            )
        }
    }

    /**
     * Record the account [userId] a sign-up created, as `docs/design/audit.md` has a sign-up recorded once it
     * completes: a Create, one Update naming the claims the person gave it, those a validation code proved and the
     * provider it linked, and an Enable MFA Factors for each second factor it enrolled: its TOTP authenticator, and
     * each passkey.
     *
     * A claim one of [providerClaims] answers is the provider's data, as at every later sign-in, and is not named.
     * [linkedProviderId] is the provider the sign-up linked, null where it linked none.
     */
    private suspend fun recordSignUp(
        userId: UUID,
        providerClaims: List<RawProviderClaims>,
        linkedProviderId: String?
    ) {
        val givenClaims = collectedClaimRepository.findByUserId(userId)
            .filter { row -> row.value != null && providerClaims.all { it.getClaimValueOrNull(row.claim) == null } }
        auditManager.recordUserCreated(userId)
        auditManager.recordUserUpdated(
            userId = userId,
            changes = AuditUserChanges(
                claimsChanged = givenClaims.map { it.claim }.distinct().sorted(),
                claimsValidated = givenClaims.filter { it.verified == true }.map { it.claim }.distinct().sorted(),
                providerLinked = linkedProviderId,
                providerUnlinked = null
            ),
            cause = AuditCause.Person(userId)
        )
        if (totpEnrollmentRepository.findByUserIdAndConfirmedDateIsNotNull(userId).isNotEmpty()) {
            auditManager.recordMfaFactorEnabled(userId, AuditAuthFactor.OTP, CredentialType.APP)
        }
        passkeyRepository.findByUserId(userId).map(passkeyMapper::toPasskey).forEach {
            auditManager.recordMfaFactorEnabled(userId, AuditAuthFactor.WEBAUTHN, it.credentialType)
        }
    }

    /**
     * The identifier claim values [userId] holds, by the claim holding them, folded the way
     * `collected_claims` compares them rather than the way it publishes them. Keyed by claim because the
     * check below is asked in those pairs; the keys it takes are not.
     */
    private suspend fun identifierValuesOf(userId: UUID, claimIds: List<String>): Map<String, String> {
        if (claimIds.isEmpty()) return emptyMap()
        return collectedClaimRepository.findByUserIdAndClaimInList(userId, claimIds)
            .mapNotNull { row ->
                val dataType = claimManager.findByIdOrNull(row.claim)?.dataType ?: return@mapNotNull null
                claimValueMapper.toFoldedValueOfStored(row.value, dataType)?.let { row.claim to it }
            }
            .toMap()
    }

    /**
     * The identities this promotion is about to make committed, as the keys every other writer of them
     * names, and the account [userId] beside them. An account holding none — no identifier claim configured,
     * no provider linked — takes nothing, and there is nothing for it to race over.
     */
    private fun keysOver(
        userId: UUID,
        identifierValues: List<String>,
        links: List<ProvisionalLink>
    ): List<LockKey> {
        val identityKeys = identifierValues.map(LockKey::IdentifierValue) +
            links.map { LockKey.ProviderSubject(it.providerId, it.subject) }
        return if (identityKeys.isEmpty()) emptyList() else identityKeys + LockKey.User(userId)
    }

    /**
     * Delete the account [userId] the interactive flow [session] signed up, and everything written against it,
     * while the session runs: the end-user went back past the sign-up. Does nothing where [userId] is not an
     * account [session] is still signing up — a committed account is never discarded.
     *
     * The session must no longer name [userId], since it refers to the account it holds. The codes the account
     * was sent go with it, which [deleteAbandoned] would skip it for: they are this session's, and the session
     * is the one letting the account go. Every other statement keeps to provisional rows, as the collection's do,
     * so nothing here reaches a committed one.
     *
     * Whatever transaction the caller holds commits the deletes together, so the account is gone in full or
     * left whole for the session or the sweep to settle.
     */
    suspend fun discard(session: OnGoingInteractiveFlowSession, userId: UUID) {
        val sessionId = session.id
        userRepository.findByIdAndSessionId(userId, sessionId) ?: return
        val userIds = listOf(userId)

        validationCodeRepository.deleteByUserIdAndSessionId(userId, sessionId)
        passwordRepository.deleteByUserIdInAndSessionIdIsNotNull(userIds)
        collectedClaimRepository.deleteByUserIdInAndSessionIdIsNotNull(userIds)
        providerUserInfoRepository.deleteByUserIdInAndSessionIdIsNotNull(userIds)
        totpEnrollmentRepository.deleteByUserIdInAndSessionIdIsNotNull(userIds)
        passkeyRepository.deleteByUserIdInAndSessionIdIsNotNull(userIds)
        userRepository.deleteByIdInAndSessionIdIsNotNull(userIds)
    }

    /**
     * Delete the accounts left behind by a sign-up that never completed, and answer how many there were.
     *
     * An account counts as abandoned when the session signing it up is **gone** — see
     * [UserRepository.findAbandoned], which is where that and the rule for skipping an account something
     * still refers to are written. Why it keys on absence, as a cleaner of its own, is
     * `docs/design/provisional-user.md`'s.
     *
     * The account's own rows go first, every one of them rather than only the provisional ones: the account
     * is going, so anything hanging off it is going too. By the [com.sympauthy.data.SessionScoped]
     * invariant those are the same set — a provisional account owns no committed row — which is why every
     * one of the five statements can carry the session id and still delete what the account holds.
     *
     * **Each statement re-asserts provisionality; none of them trusts the read that selected the account**
     * — see `docs/design/provisional-user.md`. PostgreSQL re-checks through `EvalPlanQual`, H2 through the
     * re-check it runs when the row it locked turns out to have changed.
     *
     * The five deletes commit together, holding every row they removed until then, so a promotion racing the
     * sweep is ordered against it as a whole: whichever reaches the account's rows first, the other finds them
     * as that one left them. Committed one by one, a promotion could land between two deletes and make real an
     * account the sweep had already stripped of its password or its claims.
     *
     * The accounts deleted are recorded under [CLEAN_ABANDONED_ACCOUNTS].
     */
    @Transactional
    open suspend fun deleteAbandoned(): Int {
        val userIds = userRepository.findAbandoned().mapNotNull(UserEntity::id)
        if (userIds.isEmpty()) return 0

        passwordRepository.deleteByUserIdInAndSessionIdIsNotNull(userIds)
        collectedClaimRepository.deleteByUserIdInAndSessionIdIsNotNull(userIds)
        providerUserInfoRepository.deleteByUserIdInAndSessionIdIsNotNull(userIds)
        totpEnrollmentRepository.deleteByUserIdInAndSessionIdIsNotNull(userIds)
        passkeyRepository.deleteByUserIdInAndSessionIdIsNotNull(userIds)

        return userRepository.deleteByIdInAndSessionIdIsNotNull(userIds).also {
            jobMetrics.recordDeletions(CLEAN_ABANDONED_ACCOUNTS.leaseName, "account", it.toLong())
        }
    }

    /**
     * Throw `user.promote.identifier_taken` when a committed account already holds one of the
     * [identifierValues] this promotion is about to make committed under one of the identifier claims
     * [claimIds] — [UserManager.findTakenIdentifierOrNull] is the rule. It is asked here a second
     * time in this account's life, against the same committed-only reader, because an account that
     * committed while this one was being signed up was invisible the first time.
     *
     * [userId] is the account being promoted, and exempts nothing: a provisional account owns no committed
     * row, so the reader cannot answer with one of its own. It is named because the rule is written for the
     * caller that holds an account, and this one does.
     *
     * It answers what is committed *now*, which is only worth asking under the lock its caller holds over
     * those values: the account it has to exclude commits between the sign-up's check and this one. What
     * was taken and who won it are named for an operator only; every purpose has resolved by here, so the
     * end-user's half of the failure has no step to send them back to and says nothing about either.
     */
    private suspend fun checkIdentifierClaimsStillFree(
        userId: UUID,
        claimIds: List<String>,
        identifierValues: Map<String, String>
    ) {
        val taken = userManager.findTakenIdentifierOrNull(userId, claimIds, identifierValues) ?: return
        throw businessExceptionOf(
            detailsId = "user.promote.identifier_taken",
            descriptionId = "description.user.promote.identifier_taken",
            "claim" to taken.claimId,
            "userId" to "${taken.userId}"
        )
    }

    /**
     * Throw `user.promote.provider_subject_taken` when a committed account has meanwhile been linked to one
     * of the third-party identities [links] holds provisionally.
     *
     * One statement per link rather than one over them all: the failure names the provider whose identity
     * was taken, and a single query over every subject could not say which of them lost.
     */
    private suspend fun checkProviderSubjectsStillFree(links: List<ProvisionalLink>) {
        links.forEach { link ->
            val committed = providerUserInfoRepository.findByProviderIdAndSubjectAndSessionIdIsNull(
                providerId = link.providerId,
                subject = link.subject
            )
            if (committed != null) {
                throw businessExceptionOf(
                    detailsId = "user.promote.provider_subject_taken",
                    descriptionId = "description.user.promote.provider_subject_taken",
                    "providerId" to link.providerId
                )
            }
        }
    }

    /**
     * A third-party identity this promotion holds provisionally: the pair that names it as a key, and all
     * this manager wants of the row carrying it.
     */
    internal data class ProvisionalLink(
        val providerId: String,
        val subject: String
    )
}
