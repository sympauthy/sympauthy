package com.sympauthy.business.flow.auth.manager

import com.sympauthy.business.audience.model.Audience
import com.sympauthy.business.authorization.manager.RequestedClaimsManager
import com.sympauthy.business.authorization.model.CodeChallengeMethod
import com.sympauthy.business.authorization.model.RequestedClaims
import com.sympauthy.business.authorization.model.UncheckedAuthorizationRequest
import com.sympauthy.business.claim.manager.CollectedClaimManager
import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.client.manager.ClientManager
import com.sympauthy.business.client.manager.ClientRedirectUriManager
import com.sympauthy.business.client.model.Client
import com.sympauthy.business.client.model.GrantType
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.flow.auth.model.SessionInvitationClaims
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowSessionOAuth2
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.oauth2.manager.InteractiveFlowSessionOAuth2Manager
import com.sympauthy.business.invitation.manager.InvitationManager
import com.sympauthy.business.invitation.model.LockedClaim
import com.sympauthy.business.oauth2.model.OAuth2ErrorCode
import com.sympauthy.business.scope.manager.ScopeManager
import com.sympauthy.business.scope.model.EnabledScope
import com.sympauthy.config.model.ClientTemplatesConfig
import com.sympauthy.config.model.orThrow
import com.sympauthy.config.properties.ClientTemplateConfigurationProperties.Companion.DEFAULT
import io.micronaut.http.HttpStatus.BAD_REQUEST
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.flow.Flow
import java.util.IllformedLocaleException
import java.util.Locale

/**
 * Manager providing utility methods supporting the lifecycle of interactive auth flows described in the
 * OAuth 2 like:
 * - [Authorization Code Grant](https://datatracker.ietf.org/doc/html/rfc6749#section-4.1)
 * - [Implicit Grant](https://datatracker.ietf.org/doc/html/rfc6749#section-4.2)
 *
 * This manager is responsible for:
 * - creating an [InteractiveFlowSession] using one of the grant types cited above after validation.
 * - verifying the state of an [InteractiveFlowSession].
 */
@Singleton
class InteractiveAuthFlowSessionManager(
    @Inject private val authorizationFlowManager: AuthorizationFlowManager,
    @Inject private val oauth2Manager: InteractiveFlowSessionOAuth2Manager,
    @Inject private val requestedClaimsManager: RequestedClaimsManager,
    @Inject private val clientManager: ClientManager,
    @Inject private val invitationManager: InvitationManager,
    @Inject private val collectedClaimManager: CollectedClaimManager,
    @Inject private val scopeManager: ScopeManager,
    @Inject private val clientRedirectUriManager: ClientRedirectUriManager,
    @Inject private val uncheckedClientTemplatesConfig: Flow<ClientTemplatesConfig>
) {

    /**
     * Return the default [InteractiveFlow].
     *
     * First checks the default client template for an authorization flow, then falls back
     * to the hardcoded default interactive auth flow.
     */
    suspend fun getDefaultInteractiveFlow(): InteractiveFlow {
        val templateFlow = uncheckedClientTemplatesConfig.orThrow()
            .templates[DEFAULT]?.authorizationFlow
        if (templateFlow is InteractiveFlow) {
            return templateFlow
        }
        return authorizationFlowManager.defaultInteractiveFlow
    }

    /**
     * Return the [InteractiveFlow] identified by [id].
     * Return null if not found or if not of type [InteractiveFlow].
     */
    fun findByIdOrNull(id: String?): InteractiveFlow? {
        val authorizationFlow = id?.let(authorizationFlowManager::findByIdOrNull)
        return authorizationFlow as? InteractiveFlow
    }

    /**
     * Return the [InteractiveFlow] identified by [id].
     * Otherwise, throw an unrecoverable [BusinessException] with detailsId ```flow.web.invalid_flow```.
     */
    fun findById(id: String?): InteractiveFlow {
        return findByIdOrNull(id) ?: throw businessExceptionOf(
            detailsId = "flow.web.invalid_flow",
            "flowId" to (id ?: "null")
        )
    }

    /**
     * Create a new [InteractiveFlowSession] for the end-user, answering [authorizationRequest], and return it
     * with the [InteractiveFlow] it runs in: the one the [Client] is configured with, or the default one where
     * there is no client or its flow cannot be found.
     *
     * Every parameter is checked, and the first refusal, in the order `docs/design/oauth2-authorization.md`
     * gives, is recorded on a session created already failed rather than thrown, with the OAuth2 error
     * answering it. The invitation, checked pending and of the client's audience, and the claims the `claims`
     * parameter names, as claim ids, are stored on the session's OAuth2 record. The languages `ui_locales` names
     * are kept on the session itself, a failed one included, since they frame its error page too.
     *
     * The parameters of [authorizationRequest] are expected to be non-validated as this method will perform the
     * validation and assign default values if necessary.
     */
    suspend fun startAuthorizationWith(
        authorizationRequest: UncheckedAuthorizationRequest
    ): Pair<InteractiveFlowSession, InteractiveFlow> {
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
        val defaultFlow = getDefaultInteractiveFlow()
        val (flow, flowException) = if (authorizationFlowId != null) {
            try {
                findById(authorizationFlowId) to null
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

        val (requestedClaims, requestedClaimsException) = try {
            requestedClaimsManager.parseRequestedClaims(authorizationRequest.claims) to null
        } catch (e: BusinessException) {
            RequestedClaims.NONE to e
        }

        val (codeChallenge, codeChallengeMethod, pkceException) = parseCodeChallenge(
            uncheckedCodeChallenge = authorizationRequest.codeChallenge,
            uncheckedCodeChallengeMethod = authorizationRequest.codeChallengeMethod
        )

        val maxAgeException = checkMaxAge(authorizationRequest.maxAge)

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
            pkceException to OAuth2ErrorCode.INVALID_REQUEST,
            invitationException to OAuth2ErrorCode.INVALID_REQUEST,
            maxAgeException to OAuth2ErrorCode.INVALID_REQUEST,
            requestedClaimsException to OAuth2ErrorCode.INVALID_REQUEST
        ).firstNotNullOfOrNull { (exception, error) -> exception?.let { it to error } }

        val session = oauth2Manager.startOAuth2Session(
            client = client,
            clientState = authorizationRequest.state,
            clientNonce = authorizationRequest.nonce,
            flow = flow,
            scopes = scopes,
            requestedClaims = requestedClaims,
            redirectUri = redirectUri,
            codeChallenge = codeChallenge,
            codeChallengeMethod = codeChallengeMethod,
            invitationId = invitation?.id,
            uiLocales = parseUiLocales(authorizationRequest.uiLocales),
            error = refusal?.first,
            requestError = refusal?.second
        )
        return session to flow
    }

    /**
     * Parses and validates PKCE parameters (RFC 7636).
     *
     * - If `code_challenge` is present with no method, defaults to `S256`.
     * - If the method is provided but not recognized, returns an error.
     * - If `code_challenge` is missing, returns an error (PKCE is required for all clients per OAuth 2.1).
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
     * Return the refusal [uncheckedMaxAge] earns, or null where the client sent an acceptable value or none
     * at all. It is answered rather than thrown because the authorize endpoint collects what it refuses and
     * reports the first of them on the session it creates, the way every other parameter here is refused.
     *
     * `max_age` asks, per OpenID Connect Core §3.1.2.1, for an authentication no older than that many
     * seconds, so anything but a non-negative integer is malformed. A value sent with nothing after the `=`
     * is treated as not sent, which RFC 6749 §3.1 requires of every parameter of this endpoint.
     *
     * **An acceptable value is checked and not kept, deliberately**, for the reason `docs/design/security.md`
     * gives.
     */
    internal fun checkMaxAge(uncheckedMaxAge: String?): BusinessException? {
        if (uncheckedMaxAge.isNullOrBlank()) return null
        val maxAge = uncheckedMaxAge.toLongOrNull()
        if (maxAge == null || maxAge < 0) {
            return businessExceptionOf(
                detailsId = "authorize.max_age.invalid",
                descriptionId = "description.authorize.max_age.invalid",
                values = arrayOf("maxAge" to uncheckedMaxAge)
            )
        }
        return null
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
            .filter(::isWellFormedLanguageTag)
    }

    /**
     * Return true if [tag] is well-formed by RFC 5646 §2.1, in any case and in ASCII only, as
     * [Locale.Builder.setLanguageTag] checks it. That method takes an empty [tag] as a reset rather than refusing
     * it, so an empty one is refused first.
     */
    private fun isWellFormedLanguageTag(tag: String): Boolean {
        if (tag.isEmpty()) return false
        return try {
            Locale.Builder().setLanguageTag(tag)
            true
        } catch (_: IllformedLocaleException) {
            false
        }
    }

    /**
     * The claims among [claims] the invitation bound to the [session] locks, each with the value the account it
     * brings receives for it, as [listInvitationClaims] answers them.
     */
    suspend fun listLockedClaims(
        session: OnGoingInteractiveFlowSession,
        claims: List<EnabledClaim>
    ): List<LockedClaim> {
        return listInvitationClaims(session, oauth2Manager.fetchOAuth2(session), claims).lockedClaims
    }

    /**
     * What the invitation [oauth2] binds to the [session] does to the claims among [claims]: the ones it locks,
     * each with the value the account it brings receives for it, as [InvitationManager.getLockedClaims] answers
     * them, and the ones it proposes that the person has not answered yet, each with the value they are offered,
     * as [InvitationManager.getProposedClaims] answers them.
     *
     * Both reach only the account the session signs up, the one the invitation's values are written to, so the
     * answer is [SessionInvitationClaims.NONE] on a session holding another account, and on one no invitation is
     * bound to.
     *
     * A claim is locked while no account is on the [session] yet, and once the account is the one this session
     * signed up and holds the locked value. A claim is proposed once that account is on the [session], until it
     * holds a row for the claim, with a value or without one: the person has answered the proposal then.
     */
    suspend fun listInvitationClaims(
        session: OnGoingInteractiveFlowSession,
        oauth2: InteractiveFlowSessionOAuth2,
        claims: List<EnabledClaim>
    ): SessionInvitationClaims {
        val userId = session.userId
        if (userId != null && !session.signedUp) return SessionInvitationClaims.NONE
        val invitationId = oauth2.invitationId ?: return SessionInvitationClaims.NONE
        val invitation = invitationManager.findById(invitationId)
        val claimIds = claims.map { it.id }.toSet()
        val lockedClaims = invitationManager.getLockedClaims(invitation).filter { it.claim.id in claimIds }
        if (userId == null) return SessionInvitationClaims(lockedClaims = lockedClaims, proposedClaims = emptyList())
        val proposedClaims = invitationManager.getProposedClaims(invitation).filter { it.claim.id in claimIds }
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
     * Return true if sign-up is allowed for the audience of the client that initiated the [session].
     *
     * Sign-up is allowed when the audience enables open registration, or when it enables invitation-based
     * registration and an invitation is bound to the session. Non-throwing counterpart of [checkSignUpAllowed].
     */
    suspend fun isSignUpAllowed(
        session: OnGoingInteractiveFlowSession
    ): Boolean {
        val oauth2 = oauth2Manager.fetchOAuth2(session)
        val audience = clientManager.findClientById(oauth2.clientId).audience
        return isSignUpAllowed(audience, oauth2)
    }

    private fun isSignUpAllowed(audience: Audience, oauth2: InteractiveFlowSessionOAuth2): Boolean {
        return audience.signUpEnabled || (audience.invitationEnabled && oauth2.invitationId != null)
    }

    /**
     * Check that sign-up is allowed for the audience of the client that initiated the session's [oauth2]
     * request.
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
        oauth2: InteractiveFlowSessionOAuth2,
        recoverable: Boolean
    ) {
        // Resolve the audience once, reused for the check and the error below.
        val audience = clientManager.findClientById(oauth2.clientId).audience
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
}
