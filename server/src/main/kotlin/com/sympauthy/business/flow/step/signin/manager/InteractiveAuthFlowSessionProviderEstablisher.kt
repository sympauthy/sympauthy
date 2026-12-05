package com.sympauthy.business.flow.step.signin.manager

import com.sympauthy.business.flow.type.oauth2authorize.manager.InteractiveAuthFlowSessionManager
import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.claim.manager.ClaimValueValidator
import com.sympauthy.business.claim.manager.CollectedClaimManager
import com.sympauthy.business.claim.model.CollectedClaimUpdate
import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.step.linkprovider.manager.InteractiveFlowSessionLinkProviderManager
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.type.oauth2authorize.manager.InteractiveFlowSessionOAuth2Manager
import com.sympauthy.business.invitation.manager.InvitationManager
import com.sympauthy.business.provider.manager.ProviderClaimsManager
import com.sympauthy.business.provider.model.EnabledProvider
import com.sympauthy.business.provider.model.RawProviderClaims
import com.sympauthy.business.user.manager.UserManager
import com.sympauthy.business.user.model.User
import com.sympauthy.config.model.AuthConfig
import com.sympauthy.config.model.EnabledAuthConfig
import com.sympauthy.config.model.orThrow
import com.sympauthy.platform.lock.LockKey
import com.sympauthy.platform.lock.LockManager
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.*
import kotlin.jvm.optionals.getOrNull

/**
 * Establishes the end-user of an authorization, for its sign-in or its sign-up, from a provider identity whose
 * subject is not yet linked to any account: it enforces the sign-up rules, creates the [User] with the configured
 * identifier claims, and applies the claims any invitation carries. Where `auth.user-merging-enabled` is set and
 * those claims identify an existing account, it creates nothing and puts in front of every step of the session
 * the gates that make the end-user prove that account before the provider is linked to it.
 */
@Singleton
open class InteractiveAuthFlowSessionProviderEstablisher(
    @Inject private val oauth2Manager: InteractiveFlowSessionOAuth2Manager,
    @Inject private val interactiveAuthFlowSessionManager: InteractiveAuthFlowSessionManager,
    @Inject private val linkProviderManager: InteractiveFlowSessionLinkProviderManager,
    @Inject private val invitationManager: InvitationManager,
    @Inject private val userManager: UserManager,
    @Inject private val providerClaimsManager: ProviderClaimsManager,
    @Inject private val collectedClaimManager: CollectedClaimManager,
    @Inject private val claimManager: ClaimManager,
    @Inject private val claimValueValidator: ClaimValueValidator,
    @Inject private val lockManager: LockManager,
    @Inject private val uncheckedAuthConfig: AuthConfig,
) {

    /**
     * Sign the end-user of [session] up with the identity [rawUserInfo] asserts at [provider], or, where
     * `auth.user-merging-enabled` is set and the identifier claim values it asserts identify a committed account,
     * gate the session on proving that account instead.
     *
     * The account is found by [UserManager.findByIdentifierClaims], which answers one account holding every
     * asserted value; why that read and not another is `docs/design/identifier-claims.md`. Nothing is linked
     * here, and nothing serialises the read against a writer: the link is written by the gate, under the lock
     * over the identity, against what is committed then.
     *
     * Signing in to an existing account is not a sign-up, so the sign-up rules are checked only where an account
     * is about to be created.
     *
     * An identifier claim the session's invitation locks is created holding the invitation's value, as
     * [InteractiveAuthFlowSessionManager.listLockedClaims] answers it, whatever the provider asserts for it —
     * another value, one the claim refuses, or none. The look-up for an existing account is given only what the
     * provider asserted, never the invitation's value.
     */
    suspend fun establishNewProviderUser(
        session: OnGoingInteractiveFlowSession,
        provider: EnabledProvider,
        rawUserInfo: RawProviderClaims
    ): ProviderUserEstablishment {
        val authConfig = uncheckedAuthConfig.orThrow()
        val lockedClaims = interactiveAuthFlowSessionManager.listLockedClaims(
            session = session,
            claims = claimManager.listIdentifierClaims()
        )
        val lockedClaimIds = lockedClaims.map { it.claim.id }.toSet()
        // Where no existing account can be matched, the sign-up rules answer first, before anything the identity
        // asserts is read.
        val matchedIdentifierClaims = if (authConfig.userMergingEnabled) {
            val identifierClaims = resolveIdentifierClaims(authConfig, provider, rawUserInfo, lockedClaimIds)
            val existingUser = userManager.findByIdentifierClaims(
                identifierClaims.mapValues { (_, pair) -> pair.second }
            )
            if (existingUser != null) {
                return ProviderUserEstablishment.Gated(
                    linkProviderManager.insertLinkProviderGates(
                        session = session,
                        user = existingUser,
                        providerId = provider.id,
                        subject = rawUserInfo.subject
                    )
                )
            }
            identifierClaims
        } else {
            null
        }
        val oauth2 = oauth2Manager.fetchOAuth2(session)
        interactiveAuthFlowSessionManager.checkSignUpAllowed(oauth2, recoverable = false)
        val assertedIdentifierClaims = matchedIdentifierClaims
            ?: resolveIdentifierClaims(authConfig, provider, rawUserInfo, lockedClaimIds)
        val identifierClaims = assertedIdentifierClaims + lockedClaims.associate {
            it.claim.id to (it.claim to it.value)
        }
        val user = createUserWithProviderUserInfo(session.id, identifierClaims, provider, rawUserInfo)
        oauth2.invitationId?.let {
            invitationManager.applyInvitationClaims(invitationManager.findById(it), user)
        }
        return ProviderUserEstablishment.Established(userId = user.id)
    }

    /**
     * Create a new [User] with the provider user info [providerUserInfo] and its [identifierClaims]. An account
     * this server already holds is never reached from here, so a provider asserting an identifier one of them owns
     * is refused rather than merged: the end-user has an account and signs in with it.
     *
     * An account this creates is provisional for [sessionId] until the session completes, and so is the link.
     * See [com.sympauthy.data.model.SessionScoped].
     *
     * The whole of it runs under the lock over the identity being linked, and re-reads that identity inside
     * it: the caller resolved it as unknown before this transaction began, and one of the other writers of a
     * committed link may have taken it since. See [LockKey.ProviderSubject]. The lock is held until the account,
     * its identifier claims and the link commit together, so a writer of the same subject waiting on it reads the
     * link this one wrote, and a failure partway leaves no provisional account without the link it was created
     * for.
     *
     * There is no resolving read in here. Whether an account matches every asserted value is a question only the
     * attach asks; the one this asks is whether the values are free, which [createUserWithIdentifierClaims]
     * answers and which refuses strictly more.
     */
    @Transactional
    internal open suspend fun createUserWithProviderUserInfo(
        sessionId: UUID,
        identifierClaims: Map<String, Pair<EnabledClaim, Any>>,
        provider: EnabledProvider,
        providerUserInfo: RawProviderClaims
    ): User {
        return lockManager.withLock(listOf(LockKey.ProviderSubject(provider.id, providerUserInfo.subject))) {
            checkSubjectStillFree(provider, providerUserInfo.subject)
            val user = createUserWithIdentifierClaims(sessionId, identifierClaims)
            providerClaimsManager.saveUserInfo(
                provider = provider,
                userId = user.id,
                sessionId = user.sessionId,
                rawProviderClaims = providerUserInfo
            )
            user
        }
    }

    /**
     * Throw `user.create_with_provider.subject_taken` when a committed account has been linked to the
     * [subject] of [provider] since the callback read it as unknown.
     *
     * **Recoverable on purpose.** The end-user going through the provider again resolves the link that now
     * exists and signs them in, which is the outcome they came for — where failing the flow would leave them
     * with an account they cannot reach. A provisional link written now against a subject already committed
     * elsewhere would fail at the promotion instead, at the end of the flow and with nothing left to retry.
     */
    private suspend fun checkSubjectStillFree(provider: EnabledProvider, subject: String) {
        if (providerClaimsManager.findByProviderAndSubject(provider, subject) != null) {
            throw recoverableBusinessExceptionOf(
                detailsId = "user.create_with_provider.subject_taken",
                descriptionId = "description.user.create_with_provider.subject_taken",
                "providerId" to provider.id
            )
        }
    }

    /**
     * Create the provisional account the provider's [identifierClaims] are written to, having checked that
     * a committed account does not already hold one of those values.
     *
     * Throws `user.create_with_provider.existing_user`, naming the claim that lost, when one does.
     * [UserManager.findTakenIdentifierOrNull] is the rule: a value is free across every configured
     * identifier claim or not at all, so asking instead for an account matching *every* value the provider
     * asserts lets one holding a single value through — and the account created over it dies at its own
     * promotion, unrecoverably, at the end of a flow the end-user can no longer act on. Refusing here says
     * the true thing at the moment it is still worth hearing.
     *
     * The account named is none: it does not exist yet, and the values it is about to claim are nobody's.
     *
     * **It takes no lock, deliberately.** What it creates is provisional, and the uniqueness of a
     * provisional account's identifier is settled when it is promoted, under the key that promotion takes
     * over these same values; why a write to a provisional account takes none is
     * `docs/design/provisional-user.md`.
     */
    private suspend fun createUserWithIdentifierClaims(
        sessionId: UUID,
        identifierClaims: Map<String, Pair<EnabledClaim, Any>>
    ): User {
        val updates = identifierClaims.values.map { (claim, value) ->
            CollectedClaimUpdate(claim = claim, value = Optional.of(value))
        }
        val taken = userManager.findTakenIdentifierOrNull(
            userId = null,
            claimIds = uncheckedAuthConfig.orThrow().identifierClaims,
            valuesByClaimId = collectedClaimManager.getIdentifierFoldedValuesIn(updates)
        )
        if (taken != null) {
            throw businessExceptionOf(
                "user.create_with_provider.existing_user",
                "claim" to taken.claimId,
                "userId" to "${taken.userId}"
            )
        }
        val user = userManager.createUser(sessionId)
        collectedClaimManager.update(user, updates)
        return user
    }

    /**
     * The value [providerUserInfo] asserts for each of [EnabledAuthConfig.identifierClaims], resolved
     * against the claim configuring it and cleaned by [ClaimValueValidator] the way a value collected from
     * an end-user is.
     *
     * An asserted value goes through the validator rather than onto the account as it arrived, because
     * these are the values the account is then identified by and a comparison on one of them is exact: an
     * address a provider spells in mixed case, or pads, is otherwise an identity none of this deployment's
     * own spellings ever reaches. The refusal a value that is not of its claim's type earns is the
     * validator's own, recoverable, so the end-user is returned to the step and may sign in another way.
     *
     * Throws `user.create_with_provider.missing_identifier_claim_config` where a configured identifier
     * claim names no claim this deployment declares, and `user.create_with_provider.missing_identifier_claim`
     * where the provider asserts nothing for one — which a value cleaning away to nothing at all is.
     *
     * A claim of [lockedClaimIds] is none of that: the invitation fills it, so a value the provider asserts
     * for it that the claim refuses, or none at all, leaves it out of the answer rather than refusing the
     * sign-up.
     */
    private suspend fun resolveIdentifierClaims(
        authConfig: EnabledAuthConfig,
        provider: EnabledProvider,
        providerUserInfo: RawProviderClaims,
        lockedClaimIds: Set<String>
    ): Map<String, Pair<EnabledClaim, Any>> {
        return authConfig.identifierClaims.mapNotNull { claimId ->
            val claim = claimManager.findByIdOrNull(claimId)
                ?: throw businessExceptionOf(
                    "user.create_with_provider.missing_identifier_claim_config",
                    "claim" to claimId
                )
            val assertedValue = providerUserInfo.getClaimValueOrNull(claimId)
            val value = if (claimId in lockedClaimIds) {
                assertedValue?.let { claimValueValidator.cleanValueForClaimOrNull(claim, it) }
                    ?: return@mapNotNull null
            } else {
                assertedValue?.let { claimValueValidator.validateAndCleanValueForClaim(claim, it).getOrNull() }
                    ?: throw businessExceptionOf(
                        "user.create_with_provider.missing_identifier_claim",
                        "providerId" to provider.id,
                        "claim" to claimId
                    )
            }
            claimId to (claim to value)
        }.toMap()
    }

}

/**
 * Outcome of [InteractiveAuthFlowSessionProviderEstablisher.establishNewProviderUser].
 */
sealed class ProviderUserEstablishment {

    /**
     * A new account, [userId], was created for the provider identity: the end-user signed up.
     */
    data class Established(val userId: UUID) : ProviderUserEstablishment()

    /**
     * Nobody was established: [session] now carries the gates the end-user must clear first, such as proving the
     * existing account the provider identity collided with.
     */
    data class Gated(val session: OnGoingInteractiveFlowSession) : ProviderUserEstablishment()
}
