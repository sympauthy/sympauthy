package com.sympauthy.business.flow.step.signup.manager

import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.claim.manager.ClaimValueValidator
import com.sympauthy.business.claim.manager.CollectedClaimManager
import com.sympauthy.business.claim.model.Claim
import com.sympauthy.business.claim.model.CollectedClaimUpdate
import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.manager.InteractiveFlowCredentialDispatcher
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.acceptsAnyUser
import com.sympauthy.business.flow.type.oauth2authorize.manager.InteractiveAuthFlowSessionManager
import com.sympauthy.business.flow.type.oauth2authorize.manager.InteractiveFlowSessionOAuth2Manager
import com.sympauthy.business.invitation.manager.InvitationManager
import com.sympauthy.business.invitation.model.LockedClaim
import com.sympauthy.business.password.manager.PasswordManager
import com.sympauthy.business.securitycontext.manager.UserSecurityContextManager
import com.sympauthy.business.securitycontext.model.ObservedRequest
import com.sympauthy.business.user.manager.UserManager
import com.sympauthy.config.model.AuthConfig
import com.sympauthy.config.model.orThrow
import com.sympauthy.exception.toOutcome
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics.Companion.PASSWORD
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics.Companion.SIGN_UP
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.Optional
import java.util.UUID

/**
 * Manager of the sign-up step's password: an end-user creating an account with the identifier claims and the password
 * they entered, which signs the session in as that account.
 *
 * This manager uses [CollectedClaimManager] (not consent-aware) because identifier claims may not be part of the
 * scopes requested by the client.
 */
@Singleton
open class InteractiveFlowSessionSignUpManager(
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val oauth2Manager: InteractiveFlowSessionOAuth2Manager,
    @Inject private val userSecurityContextManager: UserSecurityContextManager,
    @Inject private val claimManager: ClaimManager,
    @Inject private val collectedClaimManager: CollectedClaimManager,
    @Inject private val invitationManager: InvitationManager,
    @Inject private val passwordManager: PasswordManager,
    @Inject private val interactiveAuthFlowSessionManager: InteractiveAuthFlowSessionManager,
    @Inject private val userManager: UserManager,
    @Inject private val uncheckedAuthConfig: AuthConfig,
    @Inject private val authenticationMetrics: AuthenticationMetrics
) {

    /**
     * True if the sign-up by login/password is enabled. False otherwise.
     */
    val signUpEnabled: Boolean
        get() = uncheckedAuthConfig.orThrow().let {
            it.byPassword.enabled && it.identifierClaims.isNotEmpty()
        }

    /**
     * Create a new user with the provided claims([unfilteredUpdates]) and [password].
     *
     * Only identifier claims are saved on the created account. Any other claim present in [unfilteredUpdates] is
     * discarded, and so is the update of an identifier claim the session's invitation locks: the account holds the
     * invitation's value for it, as [InteractiveAuthFlowSessionManager.listLockedClaims] answers it.
     *
     * Throws the internal `flow.password.sign_up.disabled` while [signUpEnabled] is false, whatever the audience
     * allows: the step offers no password form then, and an account created anyway would hold a credential
     * sign-in refuses.
     *
     * Throws the recoverable `flow.password.sign_up.missing_password` where [password] is absent or blank, and
     * whatever [PasswordManager.hashPassword] refuses it with otherwise. The refusals are answered in the order
     * `docs/design/passwords.md` gives them. A value another account holds is refused as
     * [checkForConflictingUsers] says.
     *
     * Recorded as a sign-up attempt, except a post that finds the session already signed up, which creates
     * nothing.
     */
    suspend fun signUpWithClaimsAndPassword(
        session: OnGoingInteractiveFlowSession,
        unfilteredUpdates: List<CollectedClaimUpdate>,
        password: String?,
        observedRequest: ObservedRequest
    ): InteractiveFlowSession {
        // Signing up ESTABLISHES identity, so it only runs while the session may still take any account. A second
        // post — a back button, a retry, a duplicated request — would otherwise create a second account and switch
        // the session to it, orphaning the first with its password and identifier claims; and under a
        // re-authentication it would sign the session in as somebody other than the account it names. A provider's
        // identity is held to the same rule, by InteractiveFlowCredentialDispatcher.
        if (!session.acceptsAnyUser) return session
        return authenticationMetrics.recordAttempt(PASSWORD, null, SIGN_UP, Throwable::toOutcome) {
            if (!signUpEnabled) {
                throw internalBusinessExceptionOf("flow.password.sign_up.disabled")
            }
            signUp(session, unfilteredUpdates, password, observedRequest)
        }
    }

    private suspend fun signUp(
        session: OnGoingInteractiveFlowSession,
        unfilteredUpdates: List<CollectedClaimUpdate>,
        password: String?,
        observedRequest: ObservedRequest
    ): InteractiveFlowSession {
        val (updatedSession, passwordId) = createAccountWithClaimsAndPassword(session, unfilteredUpdates, password)
        userSecurityContextManager.markProven(updatedSession.id, observedRequest)
        // Creating the account is proving a credential of it: the password written above is the one this
        // person will sign in with, so the authorization carries this moment rather than none at all.
        oauth2Manager.setAuthenticationDate(updatedSession, passwordId)
        return updatedSession
    }

    /**
     * Create the account [unfilteredUpdates] and [password] describe, provisional for the [session], and bind
     * it to the session, then return the session and the identifier of the password written.
     *
     * The account, its identifier claims, its password, the claims an invitation brings and the session's binding
     * to it commit together, so a binding refused because a second post moved the session first leaves behind no
     * provisional account that the session does not name and only its expiry would collect.
     */
    @Transactional
    internal open suspend fun createAccountWithClaimsAndPassword(
        session: OnGoingInteractiveFlowSession,
        unfilteredUpdates: List<CollectedClaimUpdate>,
        password: String?
    ): Pair<OnGoingInteractiveFlowSession, UUID> {
        val oauth2 = oauth2Manager.fetchOAuth2(session)
        interactiveAuthFlowSessionManager.checkSignUpAllowed(oauth2, recoverable = true)

        val identifierClaims = claimManager.listIdentifierClaims()
        val lockedClaims = interactiveAuthFlowSessionManager.listLockedClaims(session, identifierClaims)
        val claimUpdateMap = identifierClaims.associateWith { claim ->
            lockedClaims.firstOrNull { it.claim.id == claim.id }
                ?.let { CollectedClaimUpdate(claim = claim, value = Optional.of(it.value)) }
                ?: unfilteredUpdates.firstOrNull { it.claim == claim }
        }
        val claimUpdates = claimUpdateMap.values.filterNotNull()

        checkForMissingClaims(claimUpdateMap)
        // Hashed ahead of the identifier lookup, so a password the rules refuse is answered before it, and a taken
        // identifier takes as long to answer as a free one.
        val hashedPassword = passwordManager.hashPassword(
            password,
            missingDetailsId = "flow.password.sign_up.missing_password",
            missingDescriptionId = "description.flow.password.sign_up.missing_password"
        )
        checkForConflictingUsers(claimUpdates, lockedClaims)

        val user = userManager.createUser(sessionId = session.id)
        collectedClaimManager.update(
            user = user,
            updates = claimUpdates
        )
        val passwordId = passwordManager.createPassword(user, hashedPassword)

        // The invitation's claims land on the provisional account now; the invitation itself is only spent
        // when the session completes.
        oauth2.invitationId?.let { invitationManager.applyInvitationClaims(invitationManager.findById(it), user) }

        // Update the session with the id of the user so they can retrieve their access token.
        return sessionManager.setAuthenticatedUserId(session, user.id, signedUp = true) to passwordId
    }

    /**
     * Throws a recoverable business exception with detailsId ```flow.password.sign_up.missing_claim```
     * naming a claim of [signUpClaimUpdateMap] that arrives with no value — no update submitted for it,
     * or an update carrying none.
     *
     * A claim submitted blank is one being cleared: [ClaimValueValidator] answers an empty value for it,
     * which is how a person empties a field everywhere else. Cleared here, it writes the account a row
     * holding `NULL` that no login ever matches, leaving an account nobody can sign in to. An identifier
     * claim is not optional, whatever [Claim.required] says of it, and `docs/design/identifier-claims.md` is
     * where that rule lives.
     */
    internal fun checkForMissingClaims(signUpClaimUpdateMap: Map<EnabledClaim, CollectedClaimUpdate?>) {
        val missingClaim = signUpClaimUpdateMap.filterValues { it?.value?.isPresent != true }
            .keys
            .firstOrNull()
        if (missingClaim != null) {
            throw recoverableBusinessExceptionOf(
                detailsId = "flow.password.sign_up.missing_claim",
                descriptionId = "description.flow.password.sign_up.missing_claim",
                "claim" to missingClaim.id
            )
        }
    }

    /**
     * Throws a recoverable business exception with detailsId ```flow.password.sign_up.existing```
     * if any of the [claims] conflict with another user login.
     *
     * Where the value in conflict is one of [lockedClaims], it throws the non-recoverable
     * `flow.sign_up.locked_claim_taken` instead, and does so whatever else is in conflict: nothing the person can
     * change on the step gets them past a value the invitation locks, so keeping them there would leave them
     * correcting a value that is not the one in the way.
     *
     * [UserManager.findTakenIdentifierOrNull] is the rule, including why a value has to be free
     * across every identifier claim rather than within the one offering it. The account being signed up
     * does not exist yet, so nothing is exempt and the caller is named as none.
     *
     * The values come from [CollectedClaimManager.getIdentifierFoldedValuesIn], the one place that says
     * which updates carry an identifier value and how it is folded — the spelling the rows compare on and
     * the key locks under.
     */
    internal suspend fun checkForConflictingUsers(
        claims: List<CollectedClaimUpdate>,
        lockedClaims: List<LockedClaim> = emptyList()
    ) {
        val claimIds = claims.map { it.claim.id }
        val valuesByClaimId = collectedClaimManager.getIdentifierFoldedValuesIn(claims)
        val lockedClaimIds = lockedClaims.map { it.claim.id }.toSet()
        val lockedTaken = userManager.findTakenIdentifierOrNull(
            null, claimIds, valuesByClaimId.filterKeys { it in lockedClaimIds }
        )
        if (lockedTaken != null) {
            throw businessExceptionOf(
                detailsId = "flow.sign_up.locked_claim_taken",
                descriptionId = "description.flow.sign_up.locked_claim_taken",
                "claim" to lockedTaken.claimId,
                "userId" to "${lockedTaken.userId}"
            )
        }
        // The locked values were just asked of every identifier claim, so only the typed ones are left to ask.
        val taken = userManager.findTakenIdentifierOrNull(null, claimIds, valuesByClaimId - lockedClaimIds) ?: return
        throw recoverableBusinessExceptionOf(
            detailsId = "flow.password.sign_up.existing",
            descriptionId = "description.flow.password.sign_up.existing",
            "claim" to taken.claimId,
            "userId" to "${taken.userId}"
        )
    }
}
