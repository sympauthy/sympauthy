package com.sympauthy.business.flow.step.linkprovider

import com.sympauthy.business.audit.AuditCause
import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.audit.AuditUserChanges
import com.sympauthy.business.claim.ClaimManager
import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.InteractiveFlowCredentialApplier
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.VerifiedCredential
import com.sympauthy.business.provider.EnabledProvider
import com.sympauthy.business.provider.ProviderClaimsManager
import com.sympauthy.business.provider.RawProviderClaims
import com.sympauthy.business.securitycontext.ObservedRequest
import com.sympauthy.business.user.UserManager
import com.sympauthy.config.auth.AuthConfig
import com.sympauthy.config.auth.orThrow
import com.sympauthy.platform.lock.LockKey
import com.sympauthy.platform.lock.LockManager
import com.sympauthy.platform.log.loggerForClass
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.UUID

/**
 * [InteractiveFlowCredentialApplier] for [InteractiveFlowStep.LINK_PROVIDER]: a provider identity the end-user
 * verified is **linked** to the session's account, fixed by the time this step runs. The session's account is
 * never switched, and linking authenticates nobody, so it is no attempt.
 *
 * It applies a provider identity only. A password verified while the link is current proves nothing the link
 * needs, and is applied by no step.
 */
@Singleton
class LinkProviderCredentialApplier(
    @Inject private val linkProviderManager: LinkProviderInteractiveFlowStepManager,
    @Inject private val providerClaimsManager: ProviderClaimsManager,
    @Inject private val userManager: UserManager,
    @Inject private val claimManager: ClaimManager,
    @Inject private val collectedClaimManager: CollectedClaimManager,
    @Inject private val lockManager: LockManager,
    @Inject private val uncheckedAuthConfig: AuthConfig,
    @Inject private val auditManager: AuditManager
) : InteractiveFlowCredentialApplier {

    private val logger = loggerForClass()

    override val steps = setOf(InteractiveFlowStep.LINK_PROVIDER)

    /**
     * Only the provider the link was started for may be used: any other is refused with the recoverable
     * `flow.link_provider.wrong_provider`, so a leaked state of a link session cannot be used to authorize — and
     * then link — an arbitrary provider the attacker controls.
     */
    override suspend fun checkProviderMayAuthorize(session: OnGoingInteractiveFlowSession, providerId: String) {
        val targetProviderId = linkProviderManager.fetchLinkProviderOrNull(session)?.providerId
        if (targetProviderId != providerId) {
            throw recoverableBusinessExceptionOf(
                detailsId = "flow.link_provider.wrong_provider",
                descriptionId = "description.flow.link_provider.wrong_provider"
            )
        }
    }

    /**
     * Link the provider identity [credential] holds to the session's **fixed**
     * [OnGoingInteractiveFlowSession.userId], and return the session unchanged; return null for a password.
     *
     * Where the link names the subject to link — the identity the end-user signed in with before an existing
     * account was found to hold its identifiers — an identity with another subject is refused with the
     * recoverable `flow.link_provider.wrong_subject`, and nothing is linked: the end-user approved attaching the
     * identity they signed in with, and may go through the provider again with it.
     *
     * Conflicts hard-fail (unrecoverable, so the flow fails and nothing is linked):
     * - the provider subject is already linked to **another** account (an identity cannot belong to two users);
     * - an identifier value the provider asserts is already owned by **another** account, under any of the
     *   configured identifier claims.
     *
     * A subject already linked to **this** user is an idempotent success (the stored claims are refreshed).
     *
     * Every one of those answers is [linkSubjectToUser]'s, under the lock, from a read of its own. The link the
     * callback read before this says only what was committed then, and a branch on it here would be the copy of
     * the decision that nothing serialises.
     */
    override suspend fun apply(
        session: OnGoingInteractiveFlowSession,
        credential: VerifiedCredential,
        observedRequest: ObservedRequest,
        declareKind: (String?) -> Unit
    ): InteractiveFlowSession? {
        if (credential !is VerifiedCredential.ProviderIdentity) return null
        declareKind(null)
        val provider = credential.provider
        val rawUserInfo = credential.claims
        val userId = session.userId
            ?: throw businessExceptionOf("flow.link_provider.missing_user")
        val targetSubject = linkProviderManager.fetchLinkProviderOrNull(session)?.subject
        if (targetSubject != null && targetSubject != rawUserInfo.subject) {
            throw recoverableBusinessExceptionOf(
                detailsId = "flow.link_provider.wrong_subject",
                descriptionId = "description.flow.link_provider.wrong_subject",
                "providerId" to provider.id
            )
        }

        linkSubjectToUser(provider, userId, rawUserInfo)
        return session
    }

    /**
     * Write the committed link from [provider]'s [rawUserInfo] to [userId], under the lock over every
     * identity it names.
     *
     * The subject read at the top of the callback says what was committed then, and this is a writer of
     * exactly that — as is the promotion of a provisional account, and the sign-up of one. So the read is
     * taken again here, under the key all of them name: without it two of these each find the subject free
     * and both link it, and `provider_user_info` keys on
     * `(provider_id, user_id)` and stops neither. See [LockKey.ProviderSubject].
     *
     * The identifier values the provider asserts are named in the same call, because the conflict below
     * compares on them. A promotion is what commits an account holding one, and it holds
     * [LockKey.IdentifierValue] over that value rather than over this subject: locking the subject alone
     * excludes it from nothing, so the link reads no owner, the promotion commits, and what is left is the
     * end state `flow.link_provider.identifier_conflict` exists to refuse. One call naming both, since a
     * second one in this transaction is refused.
     *
     * The link is recorded as an Update the person made, under the same lock and in the same transaction: the
     * person completing the link made it, whoever started it.
     *
     * Advancing the flow stays outside: completing takes a lock of its own, and a transaction still
     * holding this one would refuse it as a second lock naming keys this one does not hold.
     */
    private suspend fun linkSubjectToUser(
        provider: EnabledProvider,
        userId: UUID,
        rawUserInfo: RawProviderClaims
    ) {
        val asserted = getAssertedIdentifiersOrNull(rawUserInfo)
        val keys = listOf(LockKey.ProviderSubject(provider.id, rawUserInfo.subject)) + asserted?.lockKeys.orEmpty()

        lockManager.withLock(keys) {
            val committed = providerClaimsManager.findByProviderAndSubject(provider, rawUserInfo.subject)
            if (committed != null) {
                if (committed.userId == userId) {
                    // Linked to this user while this callback was in flight — the outcome it wanted.
                    providerClaimsManager.refreshUserInfo(committed, rawUserInfo)
                    return@withLock
                }
                throw businessExceptionOf(
                    "flow.link_provider.subject_conflict",
                    "providerId" to provider.id
                )
            }

            val taken = asserted?.let {
                userManager.findTakenIdentifierOrNull(userId, it.claimIds, it.valuesByClaimId)
            }
            if (taken != null) {
                // The claim the provider asserted it under, never the one the other account holds it under:
                // the first is what this callback already sent, and the second would say something about an
                // account the person linking is not entitled to hear about. The owner travels beside it for
                // the operator's half of the message, which no deployment prints unless it asks to.
                throw businessExceptionOf(
                    "flow.link_provider.identifier_conflict",
                    "providerId" to provider.id,
                    "claim" to taken.claimId,
                    "userId" to "${taken.userId}"
                )
            }

            // A permanent link, never a provisional one: the account was checked promoted when the link was put
            // on the session (LinkProviderInteractiveFlowStepManager), and promotion is one-way, so its
            // session id is null and reading it back would only re-answer that.
            providerClaimsManager.saveUserInfo(provider, userId, sessionId = null, rawUserInfo)
            auditManager.recordUserUpdated(
                userId = userId,
                changes = AuditUserChanges(providerLinked = provider.id),
                cause = AuditCause.Person(userId)
            )
            logger.debug { "Linked provider ${provider.id} (subject ${rawUserInfo.subject}) to user $userId." }
        }
    }

    /**
     * The identifier claim values [rawUserInfo] asserts, or null when there is no conflict to evaluate at
     * all — no identifier claim is configured, or the provider asserts none of them — in which case the
     * subject check remains the primary defense.
     *
     * **Whatever subset the provider does assert is the subset checked**, rather than all of them or
     * nothing, for the reason `docs/design/identifier-claims.md` gives.
     *
     * The values the check compares and the keys locking them come out of this one read, and null answers
     * for both: a key over a check that does not run excludes a promotion for nothing, and a check with no
     * key over it is the one this answer exists to keep out. An asserted value is folded by
     * [CollectedClaimManager.getFoldedValueOf], which cleans it under the claim asserting it first, so the
     * check compares it the way a collected value is compared — an address a provider capitalises is
     * otherwise a conflict nothing sees. A value that claim could hold no such value of drops out with it:
     * neither half of the pair can be formed, and no row it would have matched exists.
     */
    private fun getAssertedIdentifiersOrNull(rawUserInfo: RawProviderClaims): AssertedIdentifiers? {
        val valuesByClaimId = claimManager.listIdentifierClaims().mapNotNull { claim ->
            rawUserInfo.getClaimValueOrNull(claim)
                ?.let { collectedClaimManager.getFoldedValueOf(claim, it) }
                ?.let { claim.id to it }
        }.toMap()
        if (valuesByClaimId.isEmpty()) return null
        return AssertedIdentifiers(
            claimIds = uncheckedAuthConfig.orThrow().identifierClaims,
            valuesByClaimId = valuesByClaimId
        )
    }

    /**
     * The identifier claim values a provider asserts, folded as a collected value is compared — the one
     * spelling the link needs them in: [UserManager.findTakenIdentifierOrNull] compares committed rows on it,
     * and [LockKey.IdentifierValue] names the same value the promotion racing this one locks under.
     *
     * [claimIds] is every identifier claim this deployment configured, not only the ones asserted: the
     * conflict is any of these values under any of them, and an account holding one under a claim the
     * provider is silent about owns it just the same.
     */
    private class AssertedIdentifiers(
        val claimIds: List<String>,
        val valuesByClaimId: Map<String, String>
    ) {
        val lockKeys: List<LockKey> = valuesByClaimId.values.map(LockKey::IdentifierValue)
    }
}
