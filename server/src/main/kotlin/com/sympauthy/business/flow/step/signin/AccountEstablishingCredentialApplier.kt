package com.sympauthy.business.flow.step.signin

import com.sympauthy.business.flow.InteractiveFlowCredentialApplier
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.VerifiedCredential
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.provider.ProviderClaimsManager
import com.sympauthy.business.securitycontext.ObservedRequest
import com.sympauthy.business.securitycontext.UserSecurityContextManager
import com.sympauthy.platform.telemetry.AuthenticationMetrics.Companion.SIGN_IN
import com.sympauthy.platform.telemetry.AuthenticationMetrics.Companion.SIGN_UP
import com.sympauthy.platform.telemetry.CustomSpanTracer
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * [InteractiveFlowCredentialApplier] for [InteractiveFlowStep.SIGN_IN] and [InteractiveFlowStep.SIGN_UP]: a
 * credential the end-user verified **establishes** the account the session is for, while it may still take any
 * account. The two steps apply a credential alike, and differ only in the step they present.
 *
 * A password signs in the account it matched, and a passkey the account it belongs to, passing its second factor
 * too. A provider identity signs in the account linked to it, refreshing
 * its claims, or signs one up — or, where it collides with an existing account, puts in front of every step the
 * session carries the gates that make the end-user prove that account, as
 * [InteractiveAuthFlowSessionProviderEstablisher] decides. Creating an account and gating the session are these
 * steps' alone.
 *
 * The moment the credential was proven is stamped on the session's authorization, the one flow carrying these
 * steps, as the `auth_time` of the tokens it leads to: for a provider identity, the moment the provider states the
 * person authenticated there, or the callback where it states none.
 */
@Singleton
class AccountEstablishingCredentialApplier(
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager,
    @Inject private val userSecurityContextManager: UserSecurityContextManager,
    @Inject private val providerClaimsManager: ProviderClaimsManager,
    @Inject private val establisher: InteractiveAuthFlowSessionProviderEstablisher,
    @Inject private val customSpanTracer: CustomSpanTracer
) : InteractiveFlowCredentialApplier {

    override val steps = setOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.SIGN_UP)

    /**
     * Any enabled provider may be used: establishing an account is what a provider sign-in is for.
     */
    override suspend fun checkProviderMayAuthorize(session: OnGoingInteractiveFlowSession, providerId: String) = Unit

    /**
     * Sign [session] in as the account [credential] establishes, and return the session as it now stands.
     *
     * A provider identity linked to no account is a sign-up attempt from the moment it tries to create one, and is a
     * sign-in again where it collides with an existing account instead.
     */
    override suspend fun apply(
        session: OnGoingInteractiveFlowSession,
        credential: VerifiedCredential,
        observedRequest: ObservedRequest,
        declareKind: (String?) -> Unit
    ): InteractiveFlowSession = when (credential) {
        is VerifiedCredential.Password -> {
            // Stamped before the flow advances, because completing it is what folds the observation into the
            // person's record — one stamped afterwards would arrive a completion too late.
            userSecurityContextManager.markProven(session.id, observedRequest)
            val authenticated = sessionManager.setAuthenticatedUserId(session, credential.user.id)
            // Stamped once the session's user is this person's, which is the condition the authentication date is
            // written under.
            authorizationManager.setAuthenticationDate(authenticated, credential.passwordId)
            authenticated
        }

        is VerifiedCredential.Passkey -> {
            // Stamped before the flow advances, for the reason a password's is.
            userSecurityContextManager.markProven(session.id, observedRequest)
            val authenticated = sessionManager.setAuthenticatedUserId(session, credential.user.id)
            authorizationManager.setAuthenticationDate(
                authenticated,
                passwordId = null,
                passkeyId = credential.passkey.id
            )
            // A passkey unlocked with user verification is the second factor as well: no challenge follows it.
            sessionManager.setMfaPassed(authenticated)
        }

        is VerifiedCredential.ProviderIdentity ->
            applyProviderIdentity(session, credential, observedRequest, declareKind)
    }

    private suspend fun applyProviderIdentity(
        session: OnGoingInteractiveFlowSession,
        identity: VerifiedCredential.ProviderIdentity,
        observedRequest: ObservedRequest,
        declareKind: (String?) -> Unit
    ): InteractiveFlowSession {
        val provider = identity.provider
        val linkedUserInfo = identity.linkedUserInfo
        val (userId, signedUp) = if (linkedUserInfo == null) {
            declareKind(SIGN_UP)
            val establishment = customSpanTracer.establishAccount(provider.id) { span ->
                establisher.establishNewProviderUser(session, provider, identity.claims)
                    .also { span.setKind(if (it is ProviderUserEstablishment.Established) SIGN_UP else SIGN_IN) }
            }
            when (establishment) {
                is ProviderUserEstablishment.Established -> establishment.userId to true
                // The identity collided with an existing account, which the end-user must now prove before
                // anybody is signed in: nothing more is established here.
                is ProviderUserEstablishment.Gated -> {
                    declareKind(SIGN_IN)
                    return establishment.session
                }
            }
        } else {
            providerClaimsManager.refreshUserInfo(linkedUserInfo, identity.claims)
            linkedUserInfo.userId to false
        }
        val updatedSession = sessionManager.setAuthenticatedUserId(session, userId, signedUp = signedUp)
        // Stamped before the flow advances: completing it is what folds the observation into the person's
        // record. The provider round-trip landed in their own browser, so this is their address.
        userSecurityContextManager.markProven(updatedSession.id, observedRequest)
        // The person proved a credential to the provider, not to this server: when they did is the provider's to state,
        // and the callback resolving to the account stands for it where the provider states nothing.
        authorizationManager.setAuthenticationDate(
            updatedSession,
            passwordId = null,
            authenticationDate = identity.authenticationDate
        )
        return updatedSession
    }
}
