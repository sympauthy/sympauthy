package com.sympauthy.api.flow.step.signin

import com.sympauthy.api.FLOW_SURFACE
import com.sympauthy.api.filter.ObservedRequestFilter.Companion.OBSERVED_REQUEST
import com.sympauthy.api.flow.ProvidersController.Companion.FLOW_PROVIDER_AUTHORIZE_ENDPOINT
import com.sympauthy.api.flow.ProvidersController.Companion.FLOW_PROVIDER_ENDPOINTS
import com.sympauthy.api.flow.mapper.CollectableClaimResourceMapper
import com.sympauthy.api.flow.resource.PasswordResource
import com.sympauthy.api.flow.resource.SimpleFlowResource
import com.sympauthy.api.flow.util.FLOW_FAILURE_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_HEADER_STATE_UNAUTHORIZED_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_QUERY_STATE_UNAUTHORIZED_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_REDIRECT_RESPONSE_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_STATE_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.mapper.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.util.BODY_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.util.BODY_TOO_LARGE_RESPONSE_DESCRIPTION
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.api.util.RETRY_AFTER_HEADER_DESCRIPTION
import com.sympauthy.api.util.TEMPORARILY_UNAVAILABLE_RESPONSE_DESCRIPTION
import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.SIGN_IN_ANY_ACCOUNT
import com.sympauthy.business.flow.model.acceptsAnyUser
import com.sympauthy.business.flow.model.establishingStepOrNull
import com.sympauthy.business.flow.step.linkprovider.manager.LinkProviderInteractiveFlowStepManager
import com.sympauthy.business.flow.step.passwordreset.manager.PasswordResetInteractiveFlowStepManager
import com.sympauthy.business.flow.step.signin.manager.SignInInteractiveFlowStepManager
import com.sympauthy.business.flow.type.oauth2authorize.manager.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.password.manager.PasswordManager
import com.sympauthy.business.provider.manager.ProviderClaimsManager
import com.sympauthy.business.provider.manager.ProviderManager
import com.sympauthy.business.provider.model.EnabledProvider
import com.sympauthy.business.securitycontext.model.ObservedRequest
import com.sympauthy.business.user.manager.UserManager
import com.sympauthy.config.model.EnabledUrlsConfig
import com.sympauthy.config.model.UrlsConfig
import com.sympauthy.config.model.getUri
import com.sympauthy.config.model.orThrow
import com.sympauthy.platform.util.orDefault
import com.sympauthy.security.SecurityRule.HAS_STATE
import com.sympauthy.security.stateOrNull
import io.micronaut.http.HttpHeaders.RETRY_AFTER
import io.micronaut.http.HttpRequest
import io.micronaut.http.annotation.Body
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.Post
import io.micronaut.http.annotation.RequestAttribute
import io.micronaut.security.annotation.Secured
import io.micronaut.security.authentication.Authentication
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import jakarta.inject.Inject
import java.util.Locale

@ApiResponse(
    responseCode = "503",
    description = TEMPORARILY_UNAVAILABLE_RESPONSE_DESCRIPTION,
    headers = [
        Header(name = RETRY_AFTER, description = RETRY_AFTER_HEADER_DESCRIPTION, schema = Schema(type = "integer"))
    ]
)
@Controller("$FLOW_SURFACE/sign-in")
@Secured(HAS_STATE)
class SignInController(
    @Inject private val claimManager: ClaimManager,
    @Inject private val signInManager: SignInInteractiveFlowStepManager,
    @Inject private val passwordResetManager: PasswordResetInteractiveFlowStepManager,
    @Inject private val passwordManager: PasswordManager,
    @Inject private val providerManager: ProviderManager,
    @Inject private val providerClaimsManager: ProviderClaimsManager,
    @Inject private val authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager,
    @Inject private val linkProviderManager: LinkProviderInteractiveFlowStepManager,
    @Inject private val userManager: UserManager,
    @Inject private val pageUriMapper: InteractiveFlowStepPageUriMapper,
    @Inject private val collectableClaimResourceMapper: CollectableClaimResourceMapper,
    @Inject private val interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil,
    @Inject private val uncheckedUrlsConfig: UrlsConfig
) {

    @Operation(
        description = "Retrieve the sign-in step: the methods the end-user can sign in with. An end-user " +
            "re-authenticating is offered only the methods of the user they must prove, and is told which " +
            "provider the session will then link to it, if any. When the end-user is not expected " +
            "to sign in, for example once signed in or when an invitation sends them to sign up, the response " +
            "carries only `redirect_url`. " + FLOW_FAILURE_DESCRIPTION,
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The configuration of the sign-in step, or the `redirect_url` to send the browser " +
                    "to instead.",
                useReturnTypeSchema = true
            ),
            ApiResponse(responseCode = "400", description = FLOW_STATE_BAD_REQUEST_DESCRIPTION),
            ApiResponse(responseCode = "401", description = FLOW_QUERY_STATE_UNAUTHORIZED_DESCRIPTION)
        ],
        tags = ["flow"]
    )
    @Get
    suspend fun getSignInConfiguration(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest,
        httpRequest: HttpRequest<*>
    ): SignInFlowResource {
        val locale = httpRequest.locale.orDefault()
        return interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionWithCurrentStepThenRunAndRedirect(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            run = { session, flow, current ->
                servedSignInOrNull(session, flow, current)?.let { signIn ->
                    buildSignInConfiguration(session, flow, signIn, locale, authentication.stateOrNull)
                }
            },
            mapResultToResource = { it },
            mapRedirectUriToResource = { SignInFlowResource(redirectUrl = it.toString()) }
        )
    }

    /**
     * The sign-in step [session] is served, or null where it is not and the end-user is redirected to the step
     * [current] presents instead.
     *
     * It is served as [current] presents it, where that is a sign-in step: a re-authentication's, naming the
     * account to prove, or a sign-in's.
     *
     * Otherwise it is served as a sign-in presents it while the [session] may still take any account, unless the
     * session establishes its account by signing up and the flow has a sign-up page, which serves it instead. The
     * predicate mirrors [com.sympauthy.business.flow.step.signin.manager.SignInInteractiveFlowStepHandler] and
     * [com.sympauthy.business.flow.step.signup.manager.SignUpInteractiveFlowStepHandler], with the sign-up step
     * mapped to this page where the flow has no sign-up page, so a not-applicable step never redirects to itself.
     */
    private fun servedSignInOrNull(
        session: OnGoingInteractiveFlowSession,
        flow: InteractiveFlow,
        current: InteractiveFlowCurrentStep?
    ): InteractiveFlowStepPage.SignIn? {
        (current?.page as? InteractiveFlowStepPage.SignIn)?.let { return it }
        if (!session.acceptsAnyUser) return null
        val signUpServedElsewhere = session.establishingStepOrNull == InteractiveFlowStep.SIGN_UP &&
                flow.signUpUri != null
        return if (signUpServedElsewhere) null else SIGN_IN_ANY_ACCOUNT
    }

    private suspend fun buildSignInConfiguration(
        session: OnGoingInteractiveFlowSession,
        flow: InteractiveFlow,
        signIn: InteractiveFlowStepPage.SignIn,
        locale: Locale,
        state: String?
    ): SignInFlowResource {
        val urlsConfig = uncheckedUrlsConfig.orThrow()
        // When the step names the account to prove, only that account's methods are offered — password if it has
        // one, providers already linked to it. Otherwise every configured method is offered.
        val reauthUser = signIn.userId?.let { userManager.findById(it) }

        val password = if (
            signInManager.signInEnabled &&
            (reauthUser == null || passwordManager.hasPassword(reauthUser))
        ) {
            PasswordResource(
                identifierClaims = collectableClaimResourceMapper.toResources(
                    claimManager.listIdentifierClaims(), locale
                )
            )
        } else null

        val enabledProviders = providerManager.listEnabledProviders()
        val offeredProviders = if (reauthUser != null) {
            val linkedProviderIds = providerClaimsManager.findByUserId(reauthUser.id)
                .map { it.providerId }
                .toSet()
            enabledProviders.filter { it.id in linkedProviderIds }
        } else {
            enabledProviders
        }
        val providers = offeredProviders
            .takeIf(List<EnabledProvider>::isNotEmpty)
            ?.map { getProvider(it, session, urlsConfig) }

        val signUpRedirectUrl = if (
            signIn.signUpAllowed &&
            authorizationManager.isSignUpAllowed(session) && flow.signUpUri != null
        ) {
            pageUriMapper.getSignUpRedirectUri(session, flow)?.toString()
        } else null

        val resetPasswordRedirectUrl = if (signIn.passwordResetAllowed && passwordResetManager.isOffered(flow)) {
            pageUriMapper.getResetPasswordRedirectUriOrNull(session, flow)?.toString()
        } else null

        // A re-authenticating account with no offerable method (no password set, its providers disabled or
        // unlinked) would otherwise be served an empty sign-in page with no way to prove ownership — fail the
        // flow with a clear error instead of stranding the end-user on a dead-end step.
        if (reauthUser != null && password == null && providers == null) {
            throw businessExceptionOf(
                "flow.reauthentication.no_method",
                "description.flow.reauthentication.no_method"
            )
        }

        return SignInFlowResource(
            password = password,
            providers = providers,
            linkProvider = reauthUser?.let { getLinkProviderOrNull(session, enabledProviders) },
            signUpRedirectUrl = signUpRedirectUrl,
            resetPasswordRedirectUrl = resetPasswordRedirectUrl,
            cancelUrl = pageUriMapper.getCancelUriOrNull(session, state)?.toString()
        )
    }

    /**
     * The provider a [InteractiveFlowStep.LINK_PROVIDER] still ahead in [session] will link, among
     * [enabledProviders], or null where none is ahead or it names a provider no longer enabled.
     */
    private suspend fun getLinkProviderOrNull(
        session: OnGoingInteractiveFlowSession,
        enabledProviders: List<EnabledProvider>
    ): LinkProviderReferenceResource? {
        if (InteractiveFlowStep.LINK_PROVIDER !in session.steps ||
            InteractiveFlowStep.LINK_PROVIDER in session.completedSteps
        ) return null
        val providerId = linkProviderManager.fetchLinkProviderOrNull(session)?.providerId ?: return null
        return enabledProviders.firstOrNull { it.id == providerId }
            ?.let { LinkProviderReferenceResource(id = it.id, name = it.name) }
    }

    private suspend fun getProvider(
        provider: EnabledProvider,
        session: InteractiveFlowSession,
        urlsConfig: EnabledUrlsConfig
    ): ProviderResource {
        val authorizeUri = urlsConfig.getUri(
            FLOW_PROVIDER_ENDPOINTS + FLOW_PROVIDER_AUTHORIZE_ENDPOINT,
            "providerId" to provider.id
        )
        val authorizeUrl = pageUriMapper.appendState(session, authorizeUri)
        return ProviderResource(
            id = provider.id,
            name = provider.name,
            authorizeUrl = authorizeUrl.toString()
        )
    }

    @Operation(
        description = "Sign the end-user in with a login and a password. An end-user re-authenticating must " +
            "sign in as the user they must prove. " + FLOW_FAILURE_DESCRIPTION,
        responses = [
            ApiResponse(
                responseCode = "200",
                description = FLOW_REDIRECT_RESPONSE_DESCRIPTION,
                useReturnTypeSchema = true
            ),
            ApiResponse(
                responseCode = "400",
                description = FLOW_STATE_BAD_REQUEST_DESCRIPTION +
                    "\n- `flow.password.sign_in.invalid`: `login` or `password` is absent, or the two match no " +
                    "enabled user.\n" +
                    "- `flow.reauthentication.wrong_account`: the end-user is re-authenticating, and `login` and " +
                    "`password` are another user's.\n" +
                    BODY_BAD_REQUEST_DESCRIPTION
            ),
            ApiResponse(responseCode = "401", description = FLOW_HEADER_STATE_UNAUTHORIZED_DESCRIPTION),
            ApiResponse(responseCode = "413", description = BODY_TOO_LARGE_RESPONSE_DESCRIPTION)
        ],
        tags = ["flow"]
    )
    @Post
    suspend fun signIn(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest,
        @Body inputResource: SignInInputResource
    ): SimpleFlowResource =
        interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionWithCurrentStepThenUpdateAndRedirect(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            update = { session, _, current ->
                signInManager.signInWithPassword(
                    session = session,
                    current = current,
                    login = inputResource.login,
                    password = inputResource.password,
                    observedRequest = observedRequest
                )
            },
            mapRedirectUriToResource = { redirectUri -> SimpleFlowResource(redirectUri.toString()) }
        )
}
