package com.sympauthy.business.flow.provider

import com.sympauthy.business.authorization.Prompt
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.InteractiveFlowCredentialDispatcher
import com.sympauthy.business.flow.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowType
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.VerifiedCredential
import com.sympauthy.business.flow.recordAttemptOfDeclaredKind
import com.sympauthy.business.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2Authorize
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.provider.EnabledProvider
import com.sympauthy.business.provider.Provider
import com.sympauthy.business.provider.ProviderAuthentication
import com.sympauthy.business.provider.ProviderClaimsManager
import com.sympauthy.business.provider.ProviderClaimsResolver
import com.sympauthy.business.provider.ProviderManager
import com.sympauthy.business.provider.ProviderOAuth2AuthorizationRedirect
import com.sympauthy.business.provider.ProviderOpenIdConnectAuthorizationRedirect
import com.sympauthy.business.provider.config.ProviderAuthConfig
import com.sympauthy.business.provider.config.ProviderOAuth2Config
import com.sympauthy.business.provider.config.ProviderOpenIdConnectConfig
import com.sympauthy.business.provider.oauth2.ProviderOAuth2TokenRequest
import com.sympauthy.business.provider.oauth2.ProviderOAuth2Tokens
import com.sympauthy.business.securitycontext.ObservedRequest
import com.sympauthy.client.oauth2.INVALID_GRANT
import com.sympauthy.client.oauth2.TokenEndpointClient
import com.sympauthy.client.oauth2.tokenEndpointErrorOrNull
import com.sympauthy.platform.health.Condition
import com.sympauthy.platform.health.RemoteCallMonitor
import com.sympauthy.platform.remoteOutcome
import com.sympauthy.platform.telemetry.AuthenticationMetrics
import com.sympauthy.platform.telemetry.AuthenticationMetrics.Companion.PROVIDER
import com.sympauthy.platform.telemetry.AuthenticationMetrics.Companion.SIGN_IN
import com.sympauthy.platform.wireName
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.CancellationException
import java.net.URI
import java.time.Duration
import java.time.LocalDateTime

/**
 * Manager owning the interaction with a third-party OAuth 2 / OpenID Connect provider within an interactive
 * flow session: it drives the end-user through the provider's authorization, handles the callback, exchanges
 * the code for tokens and resolves the identity the provider vouches for.
 *
 * It is step-agnostic: what the identity does to the session, and which provider a session may be sent to, are
 * the current step's, which [InteractiveFlowCredentialDispatcher] picks from the request's
 * [InteractiveFlowCurrentStep]. What it reads of the type is how recent an authentication the client's authorization
 * request asks for, which it asks of the provider and checks on the callback, as `docs/design/security.md` says.
 */
@Singleton
open class InteractiveFlowSessionOAuth2ProviderManager(
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val providerManager: InteractiveFlowSessionProviderManager,
    @Inject private val providerConfigManager: ProviderManager,
    @Inject private val providerClaimsManager: ProviderClaimsManager,
    @Inject private val providerClaimsResolver: ProviderClaimsResolver,
    @Inject private val credentialDispatcher: InteractiveFlowCredentialDispatcher,
    @Inject private val authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager,
    @Inject private val tokenEndpointClient: TokenEndpointClient,
    @Inject private val remoteCallMonitor: RemoteCallMonitor,
    @Inject private val authenticationMetrics: AuthenticationMetrics
) {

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
     * If the provider is not found or is disabled, an unrecoverable business exception is thrown. Where [session],
     * standing where [current] says, may not be sent to that provider, the recoverable exception
     * [InteractiveFlowCredentialDispatcher.checkProviderMayAuthorize] answers is thrown instead.
     *
     * Where the authorization [session] serves asks for a recent authentication, with `max_age` or `prompt=login`,
     * an OpenID Connect provider is asked for it in turn, and an OAuth 2 provider, which can neither be asked nor
     * state when the person authenticated, is refused with the recoverable
     * `provider.recent_authentication_unsupported`. `prompt=select_account` is passed on to an OpenID Connect
     * provider as well, and refuses nothing.
     *
     * The very same [redirectUri] must later be given to [signInOrSignUpUsingProvider], since RFC 6749
     * section 4.1.3 requires the token request to repeat the redirect uri of the authorization request.
     */
    suspend fun authorizeWithProvider(
        session: OnGoingInteractiveFlowSession,
        current: InteractiveFlowCurrentStep?,
        providerId: String,
        redirectUri: URI
    ): URI {
        val provider = providerConfigManager.findByIdAndCheckEnabled(providerId)
        credentialDispatcher.checkProviderMayAuthorize(session, current, providerId)
        val authorization = fetchAuthorizationOrNull(session)
        val state = sessionManager.encodeState(session)
        return when (val auth = provider.auth) {
            is ProviderOpenIdConnectConfig -> {
                val nonce = providerManager.setProvider(session, providerId, generateNonce = true)!!
                ProviderOpenIdConnectAuthorizationRedirect(
                    openIdConnect = auth,
                    responseType = "code",
                    redirectUri = redirectUri,
                    state = state,
                    nonce = nonce,
                    maxAge = authorization?.authenticationMaxAge,
                    prompt = listOfNotNull(
                        Prompt.LOGIN.wireName.takeIf { authorization?.loginPrompted == true },
                        Prompt.SELECT_ACCOUNT.wireName.takeIf { authorization?.selectAccountPrompted == true }
                    )
                ).build()
            }

            is ProviderOAuth2Config -> {
                if (authorization?.authenticationMaxAge != null) {
                    throw recoverableBusinessExceptionOf(
                        detailsId = "provider.recent_authentication_unsupported",
                        descriptionId = "description.provider.recent_authentication_unsupported",
                        "providerId" to providerId
                    )
                }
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
     * Verify the identity the end-user authenticated with at the [Provider] identified by [providerId], then apply
     * it to [session] as the step [current] and the session pick, and return the session as it now stands.
     *
     * Verifying exchanges the code for the provider's tokens and resolves the claims they vouch for, and finds the
     * account already linked to that identity, if any. What applying it does — sign in, sign up, prove an account a
     * re-authentication names, link the provider, or nothing — is [InteractiveFlowCredentialDispatcher.apply]'s.
     *
     * [redirectUri] is the one given to [authorizeWithProvider] when this flow was started: RFC 6749 section
     * 4.1.3 requires the token request to repeat it, and a provider rejects the exchange when it differs.
     *
     * Recorded as a sign-in attempt from the moment it starts, a failed verification included, under the kind
     * applying the identity declares.
     *
     * Where the authorization [session] serves asks for a recent authentication, an identity whose provider states
     * none recent enough is refused with the recoverable `provider.authentication_too_old` before it is applied.
     */
    suspend fun signInOrSignUpUsingProvider(
        session: OnGoingInteractiveFlowSession,
        current: InteractiveFlowCurrentStep?,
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
        val identity = verifyProviderIdentity(
            session, providerId, redirectUri, authorizeCode, providerError, providerErrorDescription
        )
        credentialDispatcher.apply(session, current, identity, observedRequest, declareKind)
    }

    /**
     * Verify the callback [providerId] sent the end-user of [session] back with, and return the identity it
     * vouches for. Nothing is bound on the session, created or refreshed.
     *
     * Throws the recoverable `provider.authentication_too_old` where the authorization [session] serves asks for a
     * recent authentication and the provider states none, or one older than it accepts.
     */
    private suspend fun verifyProviderIdentity(
        session: OnGoingInteractiveFlowSession,
        providerId: String?,
        redirectUri: URI,
        authorizeCode: String?,
        providerError: String?,
        providerErrorDescription: String?
    ): VerifiedCredential.ProviderIdentity {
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
        val authentication = providerClaimsResolver.resolveAuthentication(provider, tokens, expectedNonce)
        fetchAuthorizationOrNull(session)?.authenticationMaxAge?.let {
            checkRecentEnough(provider, authentication, it)
        }

        return VerifiedCredential.ProviderIdentity(
            provider = provider,
            claims = authentication.claims,
            linkedUserInfo = providerClaimsManager.findByProviderAndSubject(
                provider = provider,
                subject = authentication.claims.subject
            ),
            authenticationDate = authentication.authenticationDate
        )
    }

    /**
     * Return the authorization [session] serves, or null where it serves none: a provider is then asked nothing of
     * the person's authentication, and nothing it states of it is checked.
     */
    private suspend fun fetchAuthorizationOrNull(
        session: OnGoingInteractiveFlowSession
    ): InteractiveFlowSessionTypeOAuth2Authorize? {
        if (session.flowType != InteractiveFlowType.OAUTH2_AUTHORIZE) return null
        return authorizationManager.fetchOAuth2(session)
    }

    /**
     * Throw the recoverable `provider.authentication_too_old` naming [provider] where [authentication] states no
     * date, or one older than [maxAge] allows by more than [CLOCK_SKEW].
     */
    private fun checkRecentEnough(provider: Provider, authentication: ProviderAuthentication, maxAge: Duration) {
        val authenticationDate = authentication.authenticationDate
        val oldestAccepted = LocalDateTime.now().minus(maxAge).minus(CLOCK_SKEW)
        if (authenticationDate == null || authenticationDate.isBefore(oldestAccepted)) {
            throw recoverableBusinessExceptionOf(
                detailsId = "provider.authentication_too_old",
                descriptionId = "description.provider.authentication_too_old",
                "providerId" to provider.id
            )
        }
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

    companion object {
        /**
         * How far a provider's clock may stand behind this server's before the moment it states a person
         * authenticated at is read as older than it was: the minute the id token's own expiry is checked with.
         */
        val CLOCK_SKEW: Duration = Duration.ofSeconds(60)
    }
}
