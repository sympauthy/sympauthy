package com.sympauthy.business.flow.type.oauth2authorize

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.authorization.CodeChallengeMethod
import com.sympauthy.business.authorization.Prompt
import com.sympauthy.business.authorization.RequestedClaims
import com.sympauthy.business.authorization.RequestedClaimsManager
import com.sympauthy.business.authorization.UncheckedAuthorizationRequest
import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.claim.EnabledClaim
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.client.ClientRedirectUriManager
import com.sympauthy.business.client.GrantType
import com.sympauthy.business.consent.ConsentedBy
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.AuthorizationFlow
import com.sympauthy.business.flow.AuthorizationFlowManager
import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.business.flow.InteractiveFlowHandBack
import com.sympauthy.business.flow.InteractiveFlowRedirectType
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowType
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.metricName
import com.sympauthy.business.invitation.InvitationManager
import com.sympauthy.business.invitation.LockedClaim
import com.sympauthy.business.oauth2.OAuth2ErrorCode
import com.sympauthy.business.provider.ProviderManager
import com.sympauthy.business.scope.ConsentableUserScope
import com.sympauthy.business.scope.EnabledScope
import com.sympauthy.business.scope.Scope
import com.sympauthy.business.scope.ScopeManager
import com.sympauthy.business.scope.granting.GrantedBy
import com.sympauthy.config.auth.AuthConfig
import com.sympauthy.config.auth.orThrow
import com.sympauthy.data.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2AuthorizeEntity
import com.sympauthy.data.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2AuthorizeRepository
import com.sympauthy.platform.isStorableText
import com.sympauthy.platform.parseLanguageTagOrNull
import com.sympauthy.platform.telemetry.FlowMetrics
import com.sympauthy.platform.telemetry.Outcome
import com.sympauthy.platform.wireName
import io.micronaut.http.HttpStatus.BAD_REQUEST
import io.micronaut.http.uri.UriBuilder
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.net.URI
import java.time.Duration
import java.time.LocalDateTime
import java.util.*

/**
 * Manager of the [InteractiveFlowType.OAUTH2_AUTHORIZE] type: an authorization request validated and its session
 * started, the OAuth2 record that start writes, read and written by this manager alone, and what the steps of an
 * authorization read of it — the client, the audience, the invitation that brought the end-user and whether it lets
 * them sign up.
 *
 * It answers the flows described in OAuth 2:
 * - [Authorization Code Grant](https://datatracker.ietf.org/doc/html/rfc6749#section-4.1)
 * - [Implicit Grant](https://datatracker.ietf.org/doc/html/rfc6749#section-4.2)
 */
@Singleton
open class OAuth2AuthorizeInteractiveFlowTypeManager(
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val authorizationFlowManager: AuthorizationFlowManager,
    @Inject private val oauth2Repository: InteractiveFlowSessionTypeOAuth2AuthorizeRepository,
    @Inject private val oauth2Mapper: InteractiveFlowSessionTypeOAuth2AuthorizeMapper,
    @Inject private val requestedClaimsManager: RequestedClaimsManager,
    @Inject private val clientManager: ClientManager,
    @Inject private val invitationManager: InvitationManager,
    @Inject private val collectedClaimManager: CollectedClaimManager,
    @Inject private val scopeManager: ScopeManager,
    @Inject private val clientRedirectUriManager: ClientRedirectUriManager,
    @Inject private val providerManager: ProviderManager,
    @Inject private val uncheckedAuthConfig: AuthConfig,
    @Inject private val flowMetrics: FlowMetrics,
) {

    /**
     * An authorization request started as its session, with the [flow] the session runs in, whether the request
     * forbids showing the end-user any page, and whether it opens on the sign-up page.
     */
    data class StartedAuthorization(
        val session: InteractiveFlowSession,
        val flow: InteractiveFlow,
        /**
         * Whether the request forbids showing the end-user any page, as `prompt` holding `none` does, alone or
         * beside other values, OpenID Connect Core §3.1.2.1.
         */
        val silent: Boolean,
        /**
         * Whether the end-user is sent to the sign-up page rather than the sign-in page the session stands on, as
         * `prompt` holding `create` asks, OpenID Connect Prompt Create 1.0 §4. The session is the same either way:
         * the sign-up page is served beside the sign-in, as when the end-user follows the sign-in page's link to it.
         */
        val opensOnSignUp: Boolean
    ) {

        /**
         * Return the page the end-user is sent to where the session stands on [page]: the sign-up page in place of
         * a sign-in that lets the end-user sign up, where the request [opensOnSignUp], and [page] otherwise.
         * Sending the end-user there writes nothing on the session, as following the sign-in page's link to it
         * writes nothing.
         */
        fun pageToOpenOn(page: InteractiveFlowStepPage): InteractiveFlowStepPage {
            return if (opensOnSignUp && page is InteractiveFlowStepPage.SignIn && page.signUpAllowed) {
                InteractiveFlowStepPage.SignUp
            } else {
                page
            }
        }
    }

    /**
     * Create a new [InteractiveFlowSession] for the end-user, answering [authorizationRequest], and return it
     * with the [InteractiveFlow] it runs in: the one the [Client] is configured with, or the default one where
     * there is no client or its flow cannot be found. Whether the request forbids showing the end-user any page is
     * returned beside them, and so is whether it opens on the sign-up page, as
     * [StartedAuthorization.opensOnSignUp] says.
     *
     * Every parameter is checked, and the first refusal, in the order `docs/design/oauth2-authorization.md`
     * gives, is recorded on a session created already failed rather than thrown, with the OAuth2 error
     * answering it. The invitation, checked pending and of the client's audience, which has to enable invitations,
     * and the claims the `claims` parameter names, as claim ids, are stored on the session's OAuth2 record. The
     * languages `ui_locales` names are kept on the session itself, a failed one included, since they frame its
     * error page too.
     *
     * The parameters of [authorizationRequest] are expected to be non-validated as this method will perform the
     * validation and assign default values if necessary.
     */
    suspend fun startAuthorizationWith(
        authorizationRequest: UncheckedAuthorizationRequest
    ): StartedAuthorization {
        val (client, clientException) = try {
            clientManager.parseRequestedClient(authorizationRequest.clientId) to null
        } catch (e: BusinessException) {
            null to e
        }
        // The client is kept when it may not use this grant: the redirect URI it declares is where that refusal
        // is answered.
        val grantException = if (client != null && !client.supportsGrantType(GrantType.AUTHORIZATION_CODE)) {
            businessExceptionOf(
                detailsId = "authorize.unauthorized_grant_type",
                descriptionId = "description.authorize.unauthorized_grant_type"
            )
        } else {
            null
        }

        val authorizationFlowId = client?.authorizationFlow?.id
        val defaultFlow = authorizationFlowManager.getDefaultInteractiveFlow()
        val (flow, flowException) = if (authorizationFlowId != null) {
            try {
                authorizationFlowManager.findInteractiveFlowById(authorizationFlowId) to null
            } catch (e: BusinessException) {
                defaultFlow to e
            }
        } else {
            defaultFlow to null
        }

        val requestObjectException = checkRequestObject(
            uncheckedRequest = authorizationRequest.requestObject,
            uncheckedRequestUri = authorizationRequest.requestObjectUri
        )

        val (scopes, scopeException) = if (client != null) {
            try {
                scopeManager.parseRequestedScopes(
                    client = client,
                    uncheckedScopes = authorizationRequest.scopes
                ) to null
            } catch (e: BusinessException) {
                emptyList<EnabledScope>() to e
            }
        } else {
            emptyList<EnabledScope>() to null
        }

        val (redirectUri, redirectUriException) = if (client != null) {
            try {
                clientRedirectUriManager.parseRequestedRedirectUri(
                    client = client,
                    uncheckedRedirectUri = authorizationRequest.redirectUri
                ) to null
            } catch (e: BusinessException) {
                null to e
            }
        } else {
            null to null
        }

        // A refused value is not stored, since the session's record could not hold it.
        val stateException = checkStorableParameter("state", authorizationRequest.state)
        val nonceException = checkStorableParameter("nonce", authorizationRequest.nonce)

        val (requestedClaims, requestedClaimsException) = try {
            requestedClaimsManager.parseRequestedClaims(authorizationRequest.claims) to null
        } catch (e: BusinessException) {
            RequestedClaims.NONE to e
        }

        val (codeChallenge, codeChallengeMethod, pkceException) = parseCodeChallenge(
            uncheckedCodeChallenge = authorizationRequest.codeChallenge,
            uncheckedCodeChallengeMethod = authorizationRequest.codeChallengeMethod
        )

        val (maxAge, maxAgeException) = parseMaxAge(authorizationRequest.maxAge)

        val promptValues = parsePromptValues(authorizationRequest.prompt)
        val promptException = checkPrompt(promptValues)
        val loginRequiredException = checkLoginRequired(promptValues)
        val consentPrompted = Prompt.CONSENT.wireName in promptValues
        val consentRequiredException = checkConsentRequired(consentPrompted, scopes, flow)

        val invitationToken = authorizationRequest.invitationToken
        val (invitation, invitationException) = if (!invitationToken.isNullOrBlank() && client != null) {
            try {
                invitationManager.validateToken(invitationToken, client.audience) to null
            } catch (e: BusinessException) {
                null to e
            }
        } else {
            null to null
        }

        // The first refusal is the one reported, with the error RFC 6749 §4.1.2.1 or OpenID Connect Core §3.1.2.6
        // names for the parameter it refuses.
        val requestObjectError = if (authorizationRequest.requestObject.isNullOrBlank()) {
            OAuth2ErrorCode.REQUEST_URI_NOT_SUPPORTED
        } else {
            OAuth2ErrorCode.REQUEST_NOT_SUPPORTED
        }
        val refusal = listOf(
            clientException to OAuth2ErrorCode.INVALID_REQUEST,
            grantException to OAuth2ErrorCode.UNAUTHORIZED_CLIENT,
            flowException to OAuth2ErrorCode.SERVER_ERROR,
            requestObjectException to requestObjectError,
            scopeException to OAuth2ErrorCode.INVALID_SCOPE,
            redirectUriException to OAuth2ErrorCode.INVALID_REQUEST,
            stateException to OAuth2ErrorCode.INVALID_REQUEST,
            nonceException to OAuth2ErrorCode.INVALID_REQUEST,
            pkceException to OAuth2ErrorCode.INVALID_REQUEST,
            invitationException to OAuth2ErrorCode.INVALID_REQUEST,
            maxAgeException to OAuth2ErrorCode.INVALID_REQUEST,
            requestedClaimsException to OAuth2ErrorCode.INVALID_REQUEST,
            promptException to OAuth2ErrorCode.INVALID_REQUEST,
            loginRequiredException to OAuth2ErrorCode.LOGIN_REQUIRED,
            consentRequiredException to OAuth2ErrorCode.CONSENT_REQUIRED
        ).firstNotNullOfOrNull { (exception, error) -> exception?.let { it to error } }

        val session = startOAuth2Session(
            client = client,
            clientState = authorizationRequest.state.takeIf { stateException == null },
            clientNonce = authorizationRequest.nonce.takeIf { nonceException == null },
            flow = flow,
            scopes = scopes,
            requestedClaims = requestedClaims,
            redirectUri = redirectUri,
            codeChallenge = codeChallenge,
            codeChallengeMethod = codeChallengeMethod,
            invitationId = invitation?.id,
            consentPrompted = consentPrompted,
            maxAge = maxAge,
            loginPrompted = Prompt.LOGIN.wireName in promptValues,
            selectAccountPrompted = Prompt.SELECT_ACCOUNT.wireName in promptValues,
            uiLocales = parseUiLocales(authorizationRequest.uiLocales),
            error = refusal?.first,
            requestError = refusal?.second
        )
        return StartedAuthorization(
            session = session,
            flow = flow,
            silent = Prompt.NONE.wireName in promptValues,
            opensOnSignUp = refusal == null && client != null && isOpenedOnSignUp(promptValues, client, flow)
        )
    }

    /**
     * Return whether an authorization request of [client] holding [promptValues], refused for nothing, opens on the
     * sign-up page of [flow]: `create` is among them, the client's audience lets the end-user sign up uninvited, and
     * that page [offers a way to sign up][isSignUpPageOffering]. `create` is served as if absent otherwise; see
     * `docs/design/oauth2-authorization.md`.
     */
    private suspend fun isOpenedOnSignUp(promptValues: Set<String>, client: Client, flow: InteractiveFlow): Boolean {
        return Prompt.CREATE.wireName in promptValues &&
            client.audience.signUpEnabled &&
            isSignUpPageOffering(flow)
    }

    /**
     * Return whether the sign-up page of [flow] offers the end-user a way to sign up, whoever they are: [flow]
     * declares a sign-up page, and signing up with a password or with a provider is enabled.
     */
    private suspend fun isSignUpPageOffering(flow: InteractiveFlow): Boolean {
        return flow.signUpUri != null &&
            (uncheckedAuthConfig.orThrow().passwordEnabled || providerManager.listEnabledProviders().isNotEmpty())
    }

    /**
     * Count [authorizationRequest], which the database's circuit breaker cut before its session could be written,
     * among the sessions started, as one refused with `temporarily_unavailable`. No session is created, since none
     * can be written.
     */
    suspend fun recordTemporarilyUnavailable(authorizationRequest: UncheckedAuthorizationRequest) {
        flowMetrics.recordStarted(
            InteractiveFlowType.OAUTH2_AUTHORIZE.metricName,
            parseRequestedClientOrNull(authorizationRequest)?.id,
            Outcome.Error(OAuth2ErrorCode.TEMPORARILY_UNAVAILABLE.errorCode)
        )
    }

    /**
     * Return the `redirect_uri` [authorizationRequest] names, carrying `temporarily_unavailable` and its `state`, as
     * RFC 6749 §4.1.2.1 sends an error back to a client. Return null where its client or its `redirect_uri` is not
     * one this server validates, since the error cannot be sent there.
     *
     * A `state` [checkStorableParameter] refuses is left out, as it is from every error the authorize endpoint sends
     * back.
     *
     * Neither check needs the database: the clients and their redirect URIs are the configuration's.
     */
    suspend fun getTemporarilyUnavailableRedirectUriOrNull(authorizationRequest: UncheckedAuthorizationRequest): URI? {
        val client = parseRequestedClientOrNull(authorizationRequest) ?: return null
        val redirectUri = try {
            clientRedirectUriManager.parseRequestedRedirectUri(client, authorizationRequest.redirectUri)
        } catch (_: BusinessException) {
            return null
        }
        val builder = UriBuilder.of(redirectUri)
            .queryParam("error", OAuth2ErrorCode.TEMPORARILY_UNAVAILABLE.errorCode)
        authorizationRequest.state
            ?.takeIf { checkStorableParameter("state", it) == null }
            ?.let { builder.queryParam("state", it) }
        return builder.build()
    }

    private suspend fun parseRequestedClientOrNull(authorizationRequest: UncheckedAuthorizationRequest): Client? =
        try {
            clientManager.parseRequestedClient(authorizationRequest.clientId)
        } catch (_: BusinessException) {
            null
        }

    /**
     * Parses and validates PKCE parameters (RFC 7636).
     *
     * - If `code_challenge` is present with no method, defaults to `S256`.
     * - If the method is provided but not recognized, returns an error.
     * - If `code_challenge` is missing, returns an error (PKCE is required for all clients per OAuth 2.1).
     * - If `code_challenge` [cannot be stored][isStorableText], returns `authorize.parameter.invalid_character`.
     */
    internal fun parseCodeChallenge(
        uncheckedCodeChallenge: String?,
        uncheckedCodeChallengeMethod: String?
    ): Triple<String?, CodeChallengeMethod?, BusinessException?> {
        if (uncheckedCodeChallenge.isNullOrBlank()) {
            return Triple(
                null, null, businessExceptionOf(
                    detailsId = "authorize.pkce.missing_code_challenge",
                    descriptionId = "description.authorize.pkce.missing_code_challenge"
                )
            )
        }

        if (!isStorableText(uncheckedCodeChallenge)) {
            return Triple(null, null, invalidCharacterExceptionOf("code_challenge"))
        }

        val method = if (uncheckedCodeChallengeMethod.isNullOrBlank()) {
            CodeChallengeMethod.S256
        } else {
            CodeChallengeMethod.fromValueOrNull(uncheckedCodeChallengeMethod)
                ?: return Triple(
                    null, null, businessExceptionOf(
                        detailsId = "authorize.pkce.unsupported_method",
                        descriptionId = "description.authorize.pkce.unsupported_method",
                        values = arrayOf("method" to uncheckedCodeChallengeMethod)
                    )
                )
        }

        return Triple(uncheckedCodeChallenge, method, null)
    }

    /**
     * Return the refusal of [uncheckedValue], what the client sent for [parameter], or null where it is absent or
     * acceptable: `authorize.parameter.invalid_character` where it [cannot be stored][isStorableText].
     */
    internal fun checkStorableParameter(parameter: String, uncheckedValue: String?): BusinessException? {
        if (uncheckedValue == null || isStorableText(uncheckedValue)) return null
        return invalidCharacterExceptionOf(parameter)
    }

    private fun invalidCharacterExceptionOf(parameter: String) = businessExceptionOf(
        detailsId = "authorize.parameter.invalid_character",
        descriptionId = "description.authorize.parameter.invalid_character",
        values = arrayOf("parameter" to parameter)
    )

    /**
     * Return the refusal of an authorization request carrying a request object, in [uncheckedRequest] or behind
     * [uncheckedRequestUri], or null where it carries neither. A value sent with nothing after the `=` is treated
     * as not sent.
     *
     * This server reads no request object, and OpenID Connect Core §6.1 and §6.2 require a server that does not to
     * refuse one rather than ignore it; why, and why it is ordered before every parameter the object may have
     * carried, is `docs/design/oauth2-authorization.md`.
     */
    internal fun checkRequestObject(uncheckedRequest: String?, uncheckedRequestUri: String?): BusinessException? {
        if (!uncheckedRequest.isNullOrBlank()) {
            return businessExceptionOf(
                detailsId = "authorize.request.unsupported",
                descriptionId = "description.authorize.request_object.unsupported"
            )
        }
        if (!uncheckedRequestUri.isNullOrBlank()) {
            return businessExceptionOf(
                detailsId = "authorize.request_uri.unsupported",
                descriptionId = "description.authorize.request_object.unsupported"
            )
        }
        return null
    }

    /**
     * Return the age [uncheckedMaxAge] names, null where the client sent none, beside the refusal it earns, null
     * where it is acceptable. The refusal is answered rather than thrown because the authorize endpoint collects what
     * it refuses and reports the first of them on the session it creates, the way every other parameter here is
     * refused.
     *
     * `max_age` asks, per OpenID Connect Core §3.1.2.1, for an authentication no older than that many
     * seconds, so anything but a non-negative integer is malformed. A value sent with nothing after the `=`
     * is treated as not sent, which RFC 6749 §3.1 requires of every parameter of this endpoint.
     */
    internal fun parseMaxAge(uncheckedMaxAge: String?): Pair<Duration?, BusinessException?> {
        if (uncheckedMaxAge.isNullOrBlank()) return null to null
        val maxAge = uncheckedMaxAge.toLongOrNull()
        if (maxAge == null || maxAge < 0) {
            return null to businessExceptionOf(
                detailsId = "authorize.max_age.invalid",
                descriptionId = "description.authorize.max_age.invalid",
                values = arrayOf("maxAge" to uncheckedMaxAge)
            )
        }
        return Duration.ofSeconds(maxAge) to null
    }

    /**
     * Return the values [uncheckedPrompt] holds, OpenID Connect Core §3.1.2.1: each space-separated value as the
     * client wrote it, case included, an empty one and a repeated one dropped. Empty where it holds no value, which
     * is how a `prompt` sent with nothing after the `=`, or holding only spaces, is treated as not sent.
     *
     * A value not in [Prompt] is kept: it is ignored only once `none` is checked, beside which it is another value.
     */
    internal fun parsePromptValues(uncheckedPrompt: String?): Set<String> {
        if (uncheckedPrompt.isNullOrBlank()) return emptySet()
        return uncheckedPrompt.split(' ')
            .filter { it.isNotEmpty() }
            .toSet()
    }

    /**
     * Return the refusal of [promptValues] holding `none` beside another value, which OpenID Connect Core
     * §3.1.2.1 has refused, or null where they do not. A value this server does not understand counts as another
     * value, so `none NONE` is refused.
     */
    internal fun checkPrompt(promptValues: Set<String>): BusinessException? {
        if (Prompt.NONE.wireName !in promptValues || promptValues.size == 1) return null
        return businessExceptionOf(
            detailsId = "authorize.prompt.none_with_other_values",
            descriptionId = "description.authorize.prompt.invalid",
            values = arrayOf("prompt" to promptValues.joinToString(" "))
        )
    }

    /**
     * Return the refusal of [promptValues] holding `none` alone, or null where they do not.
     *
     * `none` asks that the end-user be signed in without being shown a page, and this server keeps no session
     * between authorizations to sign them in from, so every such request is refused with `login_required`.
     * `login` and `select_account` are met by every authorization, which signs the end-user in, or up, anew, and asks
     * a provider they sign in through to do the same; see `docs/design/oauth2-authorization.md`.
     */
    internal fun checkLoginRequired(promptValues: Set<String>): BusinessException? {
        if (promptValues != setOf(Prompt.NONE.wireName)) return null
        return businessExceptionOf(
            detailsId = "authorize.prompt.login_required",
            descriptionId = "description.authorize.prompt.login_required"
        )
    }

    /**
     * Return the refusal of a request [consentPrompted] with `prompt=consent` asking a consentable scope among [scopes]
     * where [flow] declares no consent page, or null where it is not. OpenID Connect Core §3.1.2.1 has the server
     * return `consent_required` where it cannot obtain consent; a request asking no consentable scope has nothing to
     * obtain, and is served without a consent page. Why it is ranked after every other refusal is
     * `docs/design/oauth2-authorization.md`.
     */
    internal fun checkConsentRequired(
        consentPrompted: Boolean,
        scopes: List<EnabledScope>,
        flow: InteractiveFlow
    ): BusinessException? {
        if (!consentPrompted || flow.consentUri != null || scopes.none { it is ConsentableUserScope }) return null
        return businessExceptionOf(
            detailsId = "authorize.prompt.consent_required",
            descriptionId = "description.authorize.prompt.consent_required"
        )
    }

    /**
     * Return the languages [uncheckedUiLocales] names for the pages, OpenID Connect Core §3.1.2.1: each
     * space-separated tag that is well-formed by RFC 5646 §2.1, as the client wrote it and in its order, a
     * repeated one each time. Empty where it names none.
     *
     * **A malformed tag is dropped rather than refused**, `*` included, unlike every other parameter of the
     * request: a language is a preference, and refusing one would stop the end-user from signing in over the
     * wording of the pages. Whether a tag names a registered language, or one the pages translate, is not
     * checked here.
     */
    internal fun parseUiLocales(uncheckedUiLocales: String?): List<String> {
        if (uncheckedUiLocales.isNullOrBlank()) return emptyList()
        return uncheckedUiLocales.split(' ')
            .filter { parseLanguageTagOrNull(it) != null }
    }

    /**
     * The claims among [claims] the invitation bound to the [session] locks, each with the value the account it
     * brings receives for it, as [listInvitationClaims] answers them.
     */
    suspend fun listLockedClaims(
        session: OnGoingInteractiveFlowSession,
        claims: List<EnabledClaim>
    ): List<LockedClaim> {
        return listInvitationClaims(session, fetchOAuth2(session), claims).lockedClaims
    }

    /**
     * What the invitation [oauth2] binds to the [session] does to the claims among [claims]: the ones it locks,
     * each with the value the account it brings receives for it, as [InvitationManager.getLockedClaims] answers
     * them, and the ones it proposes that the person has not answered yet, each with the value they are offered,
     * as [InvitationManager.getProposedClaims] answers them.
     *
     * Both reach only an account [canInvitationReachAccount] answers true for, the one the invitation's values are
     * written to, so the answer is [SessionInvitationClaims.NONE] on a session holding another account, and on one
     * no invitation is bound to.
     *
     * A claim is locked while no account is on the [session] yet, and once the account is the one this session
     * signed up and holds the locked value. A claim is proposed while no account is on the [session] yet, and once
     * the account is the one this session signed up, until it holds a row for the claim, with a value or without
     * one: the person has answered the proposal then.
     *
     * The claims are answered whether or not the audience still enables invitations: a provider's sign-in reads the
     * locks before it knows whether it signs up an account at all, and what refuses the invitation is
     * [getInvitationRefusalOrNull], where it is about to reach one.
     */
    suspend fun listInvitationClaims(
        session: OnGoingInteractiveFlowSession,
        oauth2: InteractiveFlowSessionTypeOAuth2Authorize,
        claims: List<EnabledClaim>
    ): SessionInvitationClaims {
        if (!canInvitationReachAccount(session)) return SessionInvitationClaims.NONE
        val userId = session.userId
        val invitationId = oauth2.invitationId ?: return SessionInvitationClaims.NONE
        val invitation = invitationManager.findById(invitationId)
        val claimIds = claims.map { it.id }.toSet()
        val lockedClaims = invitationManager.getLockedClaims(invitation).filter { it.claim.id in claimIds }
        val proposedClaims = invitationManager.getProposedClaims(invitation).filter { it.claim.id in claimIds }
        if (userId == null) return SessionInvitationClaims(lockedClaims = lockedClaims, proposedClaims = proposedClaims)
        if (lockedClaims.isEmpty() && proposedClaims.isEmpty()) return SessionInvitationClaims.NONE
        val heldClaims = collectedClaimManager.findByUserIdAndClaims(
            userId, lockedClaims.map { it.claim } + proposedClaims.map { it.claim }
        ).associateBy { it.claim.id }
        return SessionInvitationClaims(
            lockedClaims = lockedClaims.filter { lockedClaim ->
                val heldValue = heldClaims[lockedClaim.claim.id]?.value ?: return@filter false
                collectedClaimManager.areOneValue(lockedClaim.claim, heldValue, lockedClaim.value)
            },
            proposedClaims = proposedClaims.filter { it.claim.id !in heldClaims }
        )
    }

    /**
     * Return true if an invitation bound to the [session] reaches the account the [session] holds: the one this
     * session signed up, or none yet.
     *
     * An invitation's values are written to, and the invitation spent on, an account that comes to exist, never
     * one a person signed in to; `docs/design/provisional-user.md` holds the rule.
     */
    suspend fun canInvitationReachAccount(session: OnGoingInteractiveFlowSession): Boolean {
        return session.userId == null || session.signedUp
    }

    /**
     * Return the refusal of the invitation the [oauth2] request of the [session] binds: a non-recoverable
     * `invitation.disabled` where it [reaches the account][canInvitationReachAccount] the [session] holds and the
     * audience of the client that initiated the request no longer enables invitations, or null where none is bound,
     * it reaches no account of this session, or it may still be redeemed.
     *
     * A request carrying the invitation now would be refused the same way, and nothing the person sends on a step
     * enables invitations again, so the session is failed rather than the invitation redeemed.
     */
    suspend fun getInvitationRefusalOrNull(
        session: OnGoingInteractiveFlowSession,
        oauth2: InteractiveFlowSessionTypeOAuth2Authorize
    ): BusinessException? {
        if (oauth2.invitationId == null || !canInvitationReachAccount(session)) return null
        return getInvitationRefusalOrNull(getClient(oauth2).audience, oauth2)
    }

    /**
     * Throw the refusal [getInvitationRefusalOrNull] answers for the [oauth2] request of the [session], where it
     * answers one.
     */
    suspend fun checkInvitationEnabled(
        session: OnGoingInteractiveFlowSession,
        oauth2: InteractiveFlowSessionTypeOAuth2Authorize
    ) {
        getInvitationRefusalOrNull(session, oauth2)?.let { throw it }
    }

    private fun getInvitationRefusalOrNull(
        audience: Audience,
        oauth2: InteractiveFlowSessionTypeOAuth2Authorize
    ): BusinessException? {
        if (oauth2.invitationId == null) return null
        return invitationManager.getInvitationDisabledOrNull(audience, recoverable = false)
    }

    /**
     * Return true if sign-up is allowed for the audience of the client that initiated the [oauth2] request.
     *
     * Sign-up is allowed when the audience enables open registration, or when it enables invitation-based
     * registration and an invitation is bound to the request. Non-throwing counterpart of [checkSignUpAllowed].
     */
    suspend fun isSignUpAllowed(oauth2: InteractiveFlowSessionTypeOAuth2Authorize): Boolean {
        return isSignUpAllowed(getClient(oauth2).audience, oauth2)
    }

    private fun isSignUpAllowed(audience: Audience, oauth2: InteractiveFlowSessionTypeOAuth2Authorize): Boolean {
        return audience.signUpEnabled || (audience.invitationEnabled && oauth2.invitationId != null)
    }

    /**
     * Return true if the end-user in [session] is offered the sign-up page of [flow]: [sign-up is
     * allowed][isSignUpAllowed] for them, the invitation the session binds, if any, is not
     * [refused][getInvitationRefusalOrNull], and that page offers a way to sign up — [flow] declares one, and signing
     * up with a password or with a provider is enabled.
     *
     * An invitation refused is not offered the page, since opening it fails the session.
     */
    suspend fun isSignUpOffered(session: OnGoingInteractiveFlowSession, flow: InteractiveFlow): Boolean {
        val oauth2 = fetchOAuth2(session)
        return isSignUpAllowed(oauth2) &&
            getInvitationRefusalOrNull(session, oauth2) == null &&
            isSignUpPageOffering(flow)
    }

    /**
     * Check that sign-up is allowed for the audience of the client that initiated the session's [oauth2]
     * request.
     *
     * Throws a non-recoverable `invitation.disabled`, whatever [recoverable] is, where an invitation is bound to the
     * request and the audience no longer enables invitations, as [getInvitationRefusalOrNull] answers it. An account
     * is about to be created, so the invitation reaches it.
     *
     * Throws a [BusinessException] if:
     * - Both `signUpEnabled` and `invitationEnabled` are false on the audience.
     * - `signUpEnabled` is false and `invitationEnabled` is true but no invitation is bound to the request.
     *
     * Takes the already-fetched [oauth2] record (rather than the session) so a caller that also needs it —
     * e.g. for the invitation id — fetches it once.
     *
     * [recoverable] is the flag that exception carries, and it decides where the rejection goes. Pass `true`
     * where the person is in front of the page and can supply something else, so the failure is rethrown to
     * them; pass `false` on a leg of the flow that is non-interactive, where there is nothing for anyone to
     * retry and the session is failed instead.
     *
     * The exception is built with the constructor rather than a factory because the flag is a parameter
     * here, and no factory takes it as one.
     */
    suspend fun checkSignUpAllowed(
        oauth2: InteractiveFlowSessionTypeOAuth2Authorize,
        recoverable: Boolean
    ) {
        val audience = clientManager.findClientById(oauth2.clientId).audience
        getInvitationRefusalOrNull(audience, oauth2)?.let { throw it }
        if (isSignUpAllowed(audience, oauth2)) {
            return
        }
        if (!audience.signUpEnabled && !audience.invitationEnabled) {
            throw BusinessException(
                recoverable = recoverable,
                detailsId = "flow.sign_up.disabled",
                descriptionId = "description.flow.sign_up.disabled",
                recommendedStatus = BAD_REQUEST
            )
        }
        throw BusinessException(
            recoverable = recoverable,
            detailsId = "flow.sign_up.invitation_required",
            descriptionId = "description.flow.sign_up.invitation_required",
            recommendedStatus = BAD_REQUEST
        )
    }

    /**
     * Create a new OAuth2 [InteractiveFlowSession] for the end-user and save it in the database, together
     * with its attached [InteractiveFlowSessionTypeOAuth2AuthorizeEntity] record, in a single transaction.
     *
     * The session is saved even if the validation of some parameters failed (i.e. [error] is non-null), and
     * [requestError] is then the error answering that refusal on the client's redirect URI.
     *
     * The session and its OAuth2 record are written together, so a failure saving the record leaves no session
     * behind naming an initiating client that no record backs — one no state was ever handed out for, which the
     * admin surface would list until it expired.
     */
    @Transactional
    open suspend fun startOAuth2Session(
        client: Client? = null,
        clientState: String? = null,
        clientNonce: String? = null,
        flow: AuthorizationFlow? = null,
        scopes: List<EnabledScope>? = null,
        requestedClaims: RequestedClaims = RequestedClaims.NONE,
        redirectUri: URI? = null,
        codeChallenge: String? = null,
        codeChallengeMethod: CodeChallengeMethod? = null,
        invitationId: UUID? = null,
        consentPrompted: Boolean = false,
        maxAge: Duration? = null,
        loginPrompted: Boolean = false,
        selectAccountPrompted: Boolean = false,
        uiLocales: List<String> = emptyList(),
        error: BusinessException? = null,
        requestError: OAuth2ErrorCode? = null
    ): InteractiveFlowSession {
        // The client redirect URI is where every ending goes: the code on completion, the OAuth2 error otherwise.
        val session = sessionManager.newSession(
            flowType = InteractiveFlowType.OAUTH2_AUTHORIZE,
            // An invitation is what sends the end-user to sign up rather than sign in.
            steps = listOf(
                if (invitationId != null) InteractiveFlowStep.SIGN_UP else InteractiveFlowStep.SIGN_IN,
                InteractiveFlowStep.CONSENT,
                InteractiveFlowStep.CLAIMS,
                InteractiveFlowStep.CLAIMS_VALIDATION
            ),
            initiatingClientId = client?.id,
            uiLocales = uiLocales,
            flow = flow,
            handBack = redirectUri?.let { InteractiveFlowHandBack(it, InteractiveFlowRedirectType.AUTHORIZATION_CODE) },
            error = error,
        )

        // The consentable scopes the authorization consents to once its consent step is settled; when and how is
        // decided as the session completes.
        val consentableScopes = if (error == null) {
            (scopes ?: emptyList()).filterIsInstance<ConsentableUserScope>()
        } else null

        val entity = InteractiveFlowSessionTypeOAuth2AuthorizeEntity(
            sessionId = session.id,
            clientId = client?.id,
            redirectUri = redirectUri?.toString(),
            requestedScopes = (scopes ?: emptyList()).map(Scope::scope).toTypedArray(),
            requestedIdTokenClaims = requestedClaims.idTokenClaimIds.toTypedArray(),
            requestedUserinfoClaims = requestedClaims.userInfoClaimIds.toTypedArray(),
            state = clientState,
            nonce = clientNonce,
            codeChallenge = codeChallenge,
            codeChallengeMethod = codeChallengeMethod?.value,

            invitationId = invitationId,
            requestError = requestError?.errorCode,
            consentPrompted = consentPrompted,
            maxAge = maxAge?.seconds,
            loginPrompted = loginPrompted,
            selectAccountPrompted = selectAccountPrompted,

            consentedScopes = consentableScopes?.map(Scope::scope)?.toTypedArray(),
        )
        oauth2Repository.save(entity)

        return session
    }

    /**
     * Return the [InteractiveFlowSessionTypeOAuth2Authorize] record attached to the [session], or throw an
     * unrecoverable [BusinessException] if the session has no attached OAuth2 record.
     *
     * Throws an internal [BusinessException] if the [session] is not an OAuth2 session (see [fetchOAuth2OrNull]).
     */
    suspend fun fetchOAuth2(session: InteractiveFlowSession): InteractiveFlowSessionTypeOAuth2Authorize {
        return fetchOAuth2OrNull(session) ?: throw businessExceptionOf(
            detailsId = "auth.interactive_flow_session.oauth2.missing"
        )
    }

    /**
     * Return the [InteractiveFlowSessionTypeOAuth2Authorize] record attached to the [session], or null if the session
     * has no attached OAuth2 record.
     *
     * Throws an internal [BusinessException] if the [session] does not run [InteractiveFlowType.OAUTH2_AUTHORIZE]
     * — asking for the OAuth2 request record of a non-OAuth2 session is a programming error.
     */
    suspend fun fetchOAuth2OrNull(session: InteractiveFlowSession): InteractiveFlowSessionTypeOAuth2Authorize? {
        checkAuthorization(session)
        return oauth2Repository.findBySessionId(session.id)
            ?.let(oauth2Mapper::toInteractiveFlowSessionTypeOAuth2Authorize)
    }

    /**
     * Return the [InteractiveFlowSessionTypeOAuth2Authorize] record of the authorization [session] serves, or null
     * where it runs another type, for a reader that drives a session of any type.
     *
     * Throws as [fetchOAuth2] does where [session] serves an authorization whose record is missing or cannot be read
     * back: unlike [fetchReadableOAuth2OrNull], an authorization it cannot read is not one it may act as if absent.
     */
    suspend fun fetchServedOAuth2OrNull(session: InteractiveFlowSession): InteractiveFlowSessionTypeOAuth2Authorize? {
        if (session.flowType != InteractiveFlowType.OAUTH2_AUTHORIZE) return null
        return fetchOAuth2(session)
    }

    /**
     * Return the [InteractiveFlowSessionTypeOAuth2Authorize] record attached to the [session], or null where the
     * session runs another type, carries no record, or carries one that cannot be read back. Unlike
     * [fetchOAuth2OrNull] it refuses nothing, for a reader describing a session rather than driving it.
     *
     * A request that failed validation has a record whose client and redirect URI were never known — the row is
     * written anyway, so the session can carry the error that explains itself — and
     * [InteractiveFlowSessionTypeOAuth2Authorize] admits neither as null, so reading it back is an internal failure.
     * What went wrong is on the session's own error keys, which is where a reader describing it would look.
     */
    suspend fun fetchReadableOAuth2OrNull(
        session: InteractiveFlowSession
    ): InteractiveFlowSessionTypeOAuth2Authorize? {
        if (session.flowType != InteractiveFlowType.OAUTH2_AUTHORIZE) return null
        return try {
            fetchOAuth2OrNull(session)
        } catch (_: BusinessException) {
            null
        }
    }

    /**
     * Return the client that started the [oauth2] request.
     *
     * Throws an unrecoverable [BusinessException] carrying ```client.invalid_client_id``` where the client the
     * authorization named is no longer configured.
     */
    suspend fun getClient(oauth2: InteractiveFlowSessionTypeOAuth2Authorize): Client {
        return clientManager.findClientById(oauth2.clientId)
    }

    /**
     * Record on this [session]'s OAuth2 record that the end-user has proven a credential of the
     * account the authorization is for — a password checked, a third-party provider's callback resolved
     * to that account, the account created at sign-up, or a code proving a password reset — and that the
     * credential was the password identified by [passwordId] or the passkey identified by [passkeyId], or neither where
     * both are null.
     *
     * [authenticationDate] is when it was proven, where that was elsewhere and earlier, as a provider's id token
     * states; null records now. A date later than now, which a provider whose clock runs ahead writes, records now.
     * Now is recorded beside it either way, as the moment this server saw the credential proven.
     *
     * The date it writes is what every token issued out of this authorization states as `auth_time`, so
     * **call it only where a credential has verified *and* resolved this session's user**, which is the
     * condition
     * [UserSecurityContextManager.markProven][com.sympauthy.business.securitycontext.UserSecurityContextManager.markProven]
     * is called under and for the same reason: a credential answers for whatever account matches it, and
     * a session whose user is fixed as somebody else must not be stamped by one proving a different
     * account.
     *
     * Writing it twice overwrites both, which is what a flow proving a credential a second time is owed:
     * the later proof is the one a token answers for, and the grant is tied to the password it proved.
     *
     * Throws an internal [BusinessException] where the [session] serves no authorization, as every
     * reader of this record does — a flow issuing no token has no authentication time to state — and
     * where the write moved no row. The second is why it does not answer best-effort the way the place a
     * credential was proven at does: a lost stamp here ships an authorization whose every token states
     * no `auth_time`, which a resource server reads as a token issued before the claim existed.
     */
    suspend fun setAuthenticationDate(
        session: OnGoingInteractiveFlowSession,
        passwordId: UUID?,
        passkeyId: UUID? = null,
        authenticationDate: LocalDateTime? = null
    ) {
        checkAuthorization(session)
        val now = LocalDateTime.now()
        val updated = oauth2Repository.updateAuthenticationDate(
            sessionId = session.id,
            authenticationDate = authenticationDate?.let { minOf(it, now) } ?: now,
            credentialProvenDate = now,
            passwordId = passwordId,
            passkeyId = passkeyId
        )
        checkUpdated(session, updated)
    }

    /**
     * Record that the credential proven at the authorization's authentication date was the password identified by
     * [passwordId], for a credential that only became a password once it was proven: a reset's new password is
     * written as the session completes, after the code that proved the account set the date.
     *
     * Throws as [setAuthenticationDate] does, and for the same reasons.
     */
    suspend fun setPasswordId(session: OnGoingInteractiveFlowSession, passwordId: UUID) {
        checkAuthorization(session)
        checkUpdated(session, oauth2Repository.updatePasswordId(sessionId = session.id, passwordId = passwordId))
    }

    private fun checkAuthorization(session: InteractiveFlowSession) {
        if (session.flowType != InteractiveFlowType.OAUTH2_AUTHORIZE) {
            throw internalBusinessExceptionOf(
                "auth.interactive_flow_session.oauth2.wrong_type",
                "type" to session.flowType.name
            )
        }
    }

    private fun checkUpdated(session: OnGoingInteractiveFlowSession, updated: Int) {
        if (updated == 0) {
            throw internalBusinessExceptionOf(
                "auth.interactive_flow_session.oauth2.missing",
                "sessionId" to session.id.toString()
            )
        }
    }

    /**
     * Record on [oauth2], this session's OAuth2 record, that its consentable scopes were consented, now and
     * [consentedBy], as the session completes, and return the record as it then stands.
     *
     * Throws the internal `auth.interactive_flow_session.oauth2.missing` where the session holds no OAuth2 record.
     */
    suspend fun setConsentedBy(
        session: OnGoingInteractiveFlowSession,
        oauth2: InteractiveFlowSessionTypeOAuth2Authorize,
        consentedBy: ConsentedBy
    ): InteractiveFlowSessionTypeOAuth2Authorize {
        val consentedAt = LocalDateTime.now()
        checkUpdated(session, oauth2Repository.updateConsentedAt(session.id, consentedAt, consentedBy.name))
        return oauth2.copy(consentedAt = consentedAt, consentedBy = consentedBy)
    }

    /**
     * Set and save the grantable scopes granted through granting rules for this session's OAuth2 record.
     */
    suspend fun setGrantedScopes(
        session: OnGoingInteractiveFlowSession,
        grantedScopes: List<EnabledScope>,
        grantedBy: GrantedBy
    ): InteractiveFlowSessionTypeOAuth2Authorize {
        val grantedScopeIds = grantedScopes.map(Scope::scope)
        val grantedAt = LocalDateTime.now()
        oauth2Repository.updateGrantedScopes(
            sessionId = session.id,
            grantedScopes = grantedScopeIds,
            grantedAt = grantedAt,
            grantedBy = grantedBy.name
        )
        return fetchOAuth2(session)
    }
}
