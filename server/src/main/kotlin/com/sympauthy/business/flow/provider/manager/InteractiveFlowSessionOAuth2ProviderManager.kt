package com.sympauthy.business.flow.provider.manager

import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.claim.manager.CollectedClaimManager
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.link.manager.InteractiveFlowSessionLinkProviderManager
import com.sympauthy.business.flow.manager.InteractiveFlowEngine
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.manager.recordAttemptOfDeclaredKind
import com.sympauthy.business.flow.model.InteractiveFlowPurpose
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.oauth2.manager.InteractiveFlowSessionOAuth2Manager
import com.sympauthy.business.flow.reauth.manager.InteractiveFlowSessionReauthenticationManager
import com.sympauthy.business.provider.config.model.ProviderAuthConfig
import com.sympauthy.business.provider.config.model.ProviderOAuth2Config
import com.sympauthy.business.provider.config.model.ProviderOpenIdConnectConfig
import com.sympauthy.business.provider.manager.ProviderClaimsManager
import com.sympauthy.business.provider.manager.ProviderClaimsResolver
import com.sympauthy.business.provider.manager.ProviderManager
import com.sympauthy.business.provider.model.EnabledProvider
import com.sympauthy.business.provider.model.Provider
import com.sympauthy.business.provider.model.ProviderOAuth2AuthorizationRedirect
import com.sympauthy.business.provider.model.ProviderOpenIdConnectAuthorizationRedirect
import com.sympauthy.business.provider.model.ProviderUserInfo
import com.sympauthy.business.provider.model.RawProviderClaims
import com.sympauthy.business.provider.oauth2.model.ProviderOAuth2TokenRequest
import com.sympauthy.business.provider.oauth2.model.ProviderOAuth2Tokens
import com.sympauthy.business.securitycontext.manager.UserSecurityContextManager
import com.sympauthy.business.securitycontext.model.ObservedRequest
import com.sympauthy.business.user.manager.UserManager
import com.sympauthy.client.oauth2.INVALID_GRANT
import com.sympauthy.client.oauth2.TokenEndpointClient
import com.sympauthy.client.oauth2.tokenEndpointErrorOrNull
import com.sympauthy.client.remoteOutcome
import com.sympauthy.config.model.*
import com.sympauthy.platform.lock.LockKey
import com.sympauthy.platform.lock.LockManager
import com.sympauthy.platform.monitoring.loggerForClass
import com.sympauthy.platform.monitoring.manager.RemoteCallMonitor
import com.sympauthy.platform.monitoring.model.Condition
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics.Companion.PROVIDER
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics.Companion.SIGN_IN
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics.Companion.SIGN_UP
import com.sympauthy.platform.monitoring.telemetry.manager.CustomSpanTracer
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.CancellationException
import java.net.URI
import java.util.UUID

/**
 * Manager owning the interaction with a third-party OAuth 2 / OpenID Connect provider within an interactive
 * flow session: it drives the end-user through the provider's authorization, handles the callback, exchanges
 * the code for tokens and resolves the end-user claims, then routes the outcome by the session's current
 * purpose.
 *
 * It is purpose-agnostic: nothing here reads which purpose is driving the session, so a purpose needing a
 * provider round-trip uses it unmodified. The "establish a new user" outcome, which is
 * [InteractiveFlowPurpose.OAUTH2_AUTHORIZE]'s alone, is delegated to the [ProviderUserEstablisher] seam so
 * this manager stays free of identity logic belonging to one purpose.
 */
@Singleton
open class InteractiveFlowSessionOAuth2ProviderManager(
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val oauth2Manager: InteractiveFlowSessionOAuth2Manager,
    @Inject private val providerManager: InteractiveFlowSessionProviderManager,
    @Inject private val reauthenticationManager: InteractiveFlowSessionReauthenticationManager,
    @Inject private val userSecurityContextManager: UserSecurityContextManager,
    @Inject private val providerConfigManager: ProviderManager,
    @Inject private val providerClaimsManager: ProviderClaimsManager,
    @Inject private val providerClaimsResolver: ProviderClaimsResolver,
    @Inject private val engine: InteractiveFlowEngine,
    @Inject private val tokenEndpointClient: TokenEndpointClient,
    @Inject private val establisher: ProviderUserEstablisher,
    @Inject private val linkProviderManager: InteractiveFlowSessionLinkProviderManager,
    @Inject private val userManager: UserManager,
    @Inject private val claimManager: ClaimManager,
    @Inject private val collectedClaimManager: CollectedClaimManager,
    @Inject private val lockManager: LockManager,
    @Inject private val uncheckedAuthConfig: AuthConfig,
    @Inject private val remoteCallMonitor: RemoteCallMonitor,
    @Inject private val authenticationMetrics: AuthenticationMetrics,
    @Inject private val customSpanTracer: CustomSpanTracer
) {

    private val logger = loggerForClass()

    fun getOAuth2(provider: EnabledProvider): ProviderOAuth2Config {
        if (provider.auth !is ProviderOAuth2Config) {
            throw businessExceptionOf("provider.oauth2.unsupported")
        }
        return provider.auth
    }

    /**
     * Return the URL to redirect the end-user to start the authorization process with the [Provider] identified by
     * [providerId], which sends them back to [redirectUri] once they have authenticated.
     *
     * If the provider is not found or is disabled, an unrecoverable business exception is thrown.
     *
     * The very same [redirectUri] must later be given to [signInOrSignUpUsingProvider], since RFC 6749
     * section 4.1.3 requires the token request to repeat the redirect uri of the authorization request.
     */
    suspend fun authorizeWithProvider(
        session: OnGoingInteractiveFlowSession,
        providerId: String,
        redirectUri: URI
    ): URI {
        val provider = providerConfigManager.findByIdAndCheckEnabled(providerId)
        checkProviderMayAuthorize(session, providerId)
        val state = sessionManager.encodeState(session)
        return when (val auth = provider.auth) {
            is ProviderOpenIdConnectConfig -> {
                val nonce = providerManager.setProvider(session, providerId, generateNonce = true)!!
                ProviderOpenIdConnectAuthorizationRedirect(
                    openIdConnect = auth,
                    responseType = "code",
                    redirectUri = redirectUri,
                    state = state,
                    nonce = nonce
                ).build()
            }

            is ProviderOAuth2Config -> {
                providerManager.setProvider(session, providerId)
                ProviderOAuth2AuthorizationRedirect(
                    oauth2 = auth,
                    responseType = "code",
                    redirectUri = redirectUri,
                    state = state
                ).build()
            }
        }
    }

    /**
     * Finalize the sign-in or sign-up of the end-user that authenticated through the [Provider] identified by
     * [providerId].
     *
     * This method will perform the following actions:
     * - retrieve the access token from the [Provider] to check if the user is authenticated.
     * - retrieve end-user claims from the [Provider] and store them in this authorization server database.
     * - sign in the user if the provider identity is already linked to an account.
     * - otherwise, sign up the user with the claims retrieved from the [Provider] — or, where those claims identify
     *   an existing account and `auth.user-merging-enabled` is set, put the gates in front of the authorization
     *   that make the end-user prove that account before the identity is linked to it.
     *
     * [redirectUri] is the one given to [authorizeWithProvider] when this flow was started: RFC 6749 section
     * 4.1.3 requires the token request to repeat it, and a provider rejects the exchange when it differs.
     */
    suspend fun signInOrSignUpUsingProvider(
        session: OnGoingInteractiveFlowSession,
        providerId: String?,
        redirectUri: URI,
        authorizeCode: String?,
        observedRequest: ObservedRequest,
        providerError: String? = null,
        providerErrorDescription: String? = null
    ): InteractiveFlowSession = authenticationMetrics.recordAttemptOfDeclaredKind(
        method = PROVIDER,
        // An id the configuration does not declare is the caller's to choose, and is not recorded.
        providerId = providerId?.takeIf(providerConfigManager::isDeclared),
        kind = SIGN_IN
    ) { declareKind ->
        signInOrSignUpUsingProvider(
            session, providerId, redirectUri, authorizeCode, observedRequest, providerError, providerErrorDescription,
            declareKind
        )
    }

    /**
     * What the public [signInOrSignUpUsingProvider] does, handing [declareKind] the kind of attempt the branch it
     * takes is: a sign-up from the moment it creates an account, a sign-in where its identity collides with an
     * existing account the end-user must now prove, and none where it links a provider or reaches a step where
     * signing in no longer applies. A re-authentication stays a sign-in, since it proves a credential.
     */
    private suspend fun signInOrSignUpUsingProvider(
        session: OnGoingInteractiveFlowSession,
        providerId: String?,
        redirectUri: URI,
        authorizeCode: String?,
        observedRequest: ObservedRequest,
        providerError: String?,
        providerErrorDescription: String?,
        declareKind: (String?) -> Unit
    ): InteractiveFlowSession {
        // Check if the provider returned an error instead of a code.
        if (!providerError.isNullOrBlank()) {
            throw businessExceptionOf(
                "flow.web_oauth2_provider.provider_error",
                "error" to providerError,
                "errorDescription" to (providerErrorDescription ?: "")
            )
        }

        // A callback carrying neither an error nor a code is refused as what the browser brought back rather
        // than as the provider's failure. Retrying it changes nothing, so it is non-recoverable and the person is
        // sent to the error page, to start again from the application.
        if (authorizeCode.isNullOrBlank()) {
            throw businessExceptionOf("flow.web_oauth2_provider.missing_code")
        }

        // Verify the provider ID in the callback matches the one stored during the authorization redirect.
        // Fetch the provider record once and reuse it for the nonce reconstruction below.
        val sessionProvider = providerManager.fetchProviderOrNull(session)
        val storedProviderId = sessionProvider?.providerId
        if (storedProviderId != null && storedProviderId != providerId) {
            throw businessExceptionOf(
                "flow.web_oauth2_provider.provider_mismatch",
                "expectedProviderId" to storedProviderId,
                "actualProviderId" to (providerId ?: "")
            )
        }

        val provider = providerConfigManager.findByIdAndCheckEnabled(providerId)

        val tokens = fetchTokens(provider, provider.auth, authorizeCode, redirectUri)
        val expectedNonce = providerManager.buildProviderNonceOrNull(sessionProvider)
        val rawUserInfo = providerClaimsResolver.resolveClaims(provider, tokens, expectedNonce)

        val existingUserInfo = providerClaimsManager.findByProviderAndSubject(
            provider = provider,
            subject = rawUserInfo.subject
        )

        // Never establish an account a provider round-trip was not asked to:
        // - under a re-authentication gate -> PROVE the resolved account is the one the gate names, which signs it
        //   in where the session has no user yet.
        // - user already fixed under a provider-link gate -> LINK the resolved provider to the fixed user.
        // - user already fixed but a later purpose is now active -> provider sign-in no longer applies; return
        //   the session unchanged so the flow redirects to its current step, without switching identity.
        // Sign-in/up, which establishes identity below, only runs while userId == null and no gate names one.
        if (engine.isCurrentPurpose(session, InteractiveFlowPurpose.REAUTHENTICATION)) {
            return proveReauthenticatedProviderUser(session, existingUserInfo, rawUserInfo, observedRequest)
        }
        if (session.userId != null) {
            declareKind(null)
            return when (engine.currentPurposeOrNull(session)) {
                InteractiveFlowPurpose.LINK_PROVIDER -> linkProviderToSessionUser(session, provider, rawUserInfo)
                else -> session
            }
        }

        val (userId, signedUp) = if (existingUserInfo == null) {
            declareKind(SIGN_UP)
            val establishment = customSpanTracer.establishAccount(provider.id) { span ->
                establisher.establishNewProviderUser(session, provider, rawUserInfo)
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
            providerClaimsManager.refreshUserInfo(existingUserInfo, rawUserInfo)
            existingUserInfo.userId to false
        }
        val updatedSession = sessionManager.setAuthenticatedUserId(session, userId, signedUp = signedUp)
        // Stamped before the flow advances: completing it is what folds the observation into the person's
        // record. The provider round-trip landed in their own browser, so this is their address.
        userSecurityContextManager.markProven(updatedSession.id, observedRequest)
        // The callback resolving to the account is the moment the credential was proven, and this branch
        // is the one an authorization reaches — the two above it confirm or link against a fixed user and
        // belong to purposes that issue no token.
        oauth2Manager.setAuthenticationDate(updatedSession, passwordId = null)
        return updatedSession
    }

    /**
     * Reject with a recoverable error unless [session] may send the end-user to authorize with [providerId].
     *
     * A provider round-trip establishes an account only on a session with no user and no re-authentication gate
     * pending: a plain sign-in, where any provider goes. Everywhere else it may only prove an account already
     * named, with a provider already linked to it — the one a re-authentication gate names, or the session's
     * fixed user. The one exception is the LINK_PROVIDER purpose, which authorizes a not-yet-linked provider:
     * there the provider must be exactly the link intent, so a stolen link-session state cannot authorize an
     * arbitrary provider.
     */
    private suspend fun checkProviderMayAuthorize(session: OnGoingInteractiveFlowSession, providerId: String) {
        if (session.userId == null && InteractiveFlowPurpose.REAUTHENTICATION !in session.purposes) return
        when (engine.currentPurposeOrNull(session)) {
            InteractiveFlowPurpose.LINK_PROVIDER -> requireProviderIsLinkTarget(session, providerId)
            InteractiveFlowPurpose.REAUTHENTICATION -> requireProviderLinkedTo(
                reauthenticationManager.fetchReauthenticationOrNull(session)?.userId,
                providerId
            )
            else -> requireProviderLinkedTo(session.userId, providerId)
        }
    }

    /**
     * Reject with a recoverable error unless the [providerId] is a provider already linked to the account
     * [userId], so only the account's own providers can be used to prove ownership of it. No account at all is
     * refused the same way.
     */
    private suspend fun requireProviderLinkedTo(userId: UUID?, providerId: String) {
        if (userId == null ||
            providerClaimsManager.findByUserIdAndProviderIdOrNull(userId, providerId) == null
        ) {
            throw recoverableBusinessExceptionOf(
                detailsId = "flow.reauthentication.provider_not_linked",
                descriptionId = "description.flow.reauthentication.provider_not_linked"
            )
        }
    }

    /**
     * Re-authentication path: the provider account just proven must be already linked to the account the
     * re-authentication gate of [session] names — **prove, never establish another**. On a match, refresh the
     * stored claims and record the proof, which signs that account in where the session has no user yet. If the
     * subject is unknown or linked to a different account, reject with a recoverable
     * `flow.reauthentication.provider_not_linked` (retry on the sign-in step); no account is established.
     */
    private suspend fun proveReauthenticatedProviderUser(
        session: OnGoingInteractiveFlowSession,
        existingUserInfo: ProviderUserInfo?,
        rawUserInfo: RawProviderClaims,
        observedRequest: ObservedRequest
    ): InteractiveFlowSession {
        val reauthentication = reauthenticationManager.fetchReauthenticationOrNull(session)
        if (reauthentication == null || existingUserInfo?.userId != reauthentication.userId) {
            throw recoverableBusinessExceptionOf(
                detailsId = "flow.reauthentication.provider_not_linked",
                descriptionId = "description.flow.reauthentication.provider_not_linked"
            )
        }
        providerClaimsManager.refreshUserInfo(existingUserInfo, rawUserInfo)
        // After the check above: until then the round-trip proves an account, not the one this gate names.
        return reauthenticationManager.markAccountProven(session, reauthentication, null, observedRequest)
    }

    /**
     * Reject with a recoverable error unless [providerId] is exactly the provider the LINK_PROVIDER session was
     * created to link (its link-provider record). This enforces the link intent so a leaked link-session state
     * cannot be used to authorize — and then link — an arbitrary provider the attacker controls.
     */
    private suspend fun requireProviderIsLinkTarget(
        session: OnGoingInteractiveFlowSession,
        providerId: String
    ) {
        val targetProviderId = linkProviderManager.fetchLinkProviderOrNull(session)?.providerId
        if (targetProviderId != providerId) {
            throw recoverableBusinessExceptionOf(
                detailsId = "flow.link_provider.wrong_provider",
                descriptionId = "description.flow.link_provider.wrong_provider"
            )
        }
    }

    /**
     * Provider-link path: link the resolved provider account to the session's **fixed**
     * [OnGoingInteractiveFlowSession.userId]. The session user is never switched — linking only ever attaches
     * a provider to the already-identified account.
     *
     * Where the link intent names the subject to link — the identity the end-user signed in with before an
     * existing account was found to hold its identifiers — an identity with another subject is refused with the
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
     * Every one of those answers is [linkSubjectToUser]'s, under the lock, from a read of its own. The
     * subject the callback resolved before this says only what was committed then, and a branch on it here
     * would be the copy of the decision that nothing serialises.
     */
    private suspend fun linkProviderToSessionUser(
        session: OnGoingInteractiveFlowSession,
        provider: EnabledProvider,
        rawUserInfo: RawProviderClaims
    ): InteractiveFlowSession {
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
            // on the session (InteractiveFlowSessionLinkProviderManager), and promotion is one-way, so its
            // session id is null and reading it back would only re-answer that.
            providerClaimsManager.saveUserInfo(provider, userId, sessionId = null, rawUserInfo)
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

    /**
     * Exchange the [authorizeCode] the [provider] sent back to [redirectUri] at its token endpoint, which [auth]
     * names, for the tokens it issues.
     *
     * Throws `provider.token.code_refused` where the provider answers `invalid_grant`, the error it refuses an
     * authorization code with, `provider.token.request_refused` where it answers any other error of RFC 6749
     * §5.2, `provider.token.failed` where it cannot be reached, does not answer in time or answers with something
     * that is neither tokens nor such an error, and `flow.web_oauth2_provider.unsupported_token_type` where the
     * tokens are not bearer tokens.
     */
    suspend fun fetchTokens(
        provider: Provider,
        auth: ProviderAuthConfig,
        authorizeCode: String,
        redirectUri: URI
    ): ProviderOAuth2Tokens {
        val oauth2Config = when (auth) {
            is ProviderOAuth2Config -> auth
            is ProviderOpenIdConnectConfig -> ProviderOAuth2Config(
                clientId = auth.clientId,
                clientSecret = auth.clientSecret,
                scopes = auth.scopes,
                authorizationUri = auth.authorizationUri,
                tokenUri = auth.tokenUri
            )
        }
        val request = ProviderOAuth2TokenRequest(
            oauth2 = oauth2Config,
            authorizeCode = authorizeCode,
            redirectUri = redirectUri
        )
        val response = try {
            remoteCallMonitor.observe(Condition.Provider(provider.id), "token", Throwable::remoteOutcome) {
                tokenEndpointClient.fetchTokens(request)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            // Only a refused code is what the callback carried, and only a new authorization replaces it; any
            // other error names this server's request, and the rest is the provider failing.
            throw when (val error = e.tokenEndpointErrorOrNull()) {
                null -> internalBusinessExceptionOf("provider.token.failed", e, "providerId" to provider.id)
                INVALID_GRANT -> businessExceptionOf(
                    "provider.token.code_refused",
                    "providerId" to provider.id,
                    throwable = e
                )
                else -> internalBusinessExceptionOf(
                    "provider.token.request_refused",
                    e,
                    "providerId" to provider.id,
                    "error" to error
                )
            }
        }

        // Verify token type is Bearer (RFC 6749 §7.1)
        if (!response.tokenType.equals("Bearer", ignoreCase = true)) {
            throw businessExceptionOf(
                "flow.web_oauth2_provider.unsupported_token_type",
                "tokenType" to response.tokenType,
                "providerId" to provider.id
            )
        }

        return ProviderOAuth2Tokens(
            accessToken = response.accessToken,
            refreshToken = response.refreshToken,
            idToken = response.idToken
        )
    }
}
