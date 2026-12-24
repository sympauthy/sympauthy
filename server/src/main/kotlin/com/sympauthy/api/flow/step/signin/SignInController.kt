package com.sympauthy.api.flow.step.signin

import com.sympauthy.api.BODY_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.BODY_TOO_LARGE_RESPONSE_DESCRIPTION
import com.sympauthy.api.FLOW_SURFACE
import com.sympauthy.api.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.api.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.TemporarilyUnavailableResponse
import com.sympauthy.api.flow.CollectableClaimResourceMapper
import com.sympauthy.api.flow.FLOW_FAILURE_DESCRIPTION
import com.sympauthy.api.flow.FLOW_HEADER_STATE_UNAUTHORIZED_DESCRIPTION
import com.sympauthy.api.flow.FLOW_OFF_STEP_ACTION_DESCRIPTION
import com.sympauthy.api.flow.FLOW_OFF_STEP_GET_DESCRIPTION
import com.sympauthy.api.flow.FLOW_QUERY_STATE_UNAUTHORIZED_DESCRIPTION
import com.sympauthy.api.flow.FLOW_REDIRECT_RESPONSE_DESCRIPTION
import com.sympauthy.api.flow.FLOW_STATE_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.flow.InteractiveFlowRoute
import com.sympauthy.api.flow.PasskeyAssertionInputResource
import com.sympauthy.api.flow.PasskeyResourceMapper
import com.sympauthy.api.flow.PasswordResource
import com.sympauthy.api.flow.ProviderResourceMapper
import com.sympauthy.api.flow.SimpleFlowResource
import com.sympauthy.business.claim.ClaimManager
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.business.flow.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.SIGN_IN_ANY_ACCOUNT
import com.sympauthy.business.flow.step.linkprovider.LinkProviderInteractiveFlowStepManager
import com.sympauthy.business.flow.step.passwordreset.PasswordResetInteractiveFlowStepManager
import com.sympauthy.business.flow.step.signin.SignInInteractiveFlowStepManager
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.password.PasswordManager
import com.sympauthy.business.provider.EnabledProvider
import com.sympauthy.business.provider.ProviderClaimsManager
import com.sympauthy.business.provider.ProviderManager
import com.sympauthy.business.securitycontext.ObservedRequest
import com.sympauthy.business.user.UserManager
import com.sympauthy.platform.orDefault
import com.sympauthy.platform.telemetry.ObservedRequestFilter.Companion.OBSERVED_REQUEST
import com.sympauthy.security.SecurityRule.HAS_STATE
import com.sympauthy.security.stateOrNull
import io.micronaut.http.HttpRequest
import io.micronaut.http.annotation.Body
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.Post
import io.micronaut.http.annotation.RequestAttribute
import io.micronaut.security.annotation.Secured
import io.micronaut.security.authentication.Authentication
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import jakarta.inject.Inject
import java.util.Locale

@TemporarilyUnavailableResponse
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
    @Inject private val providerResourceMapper: ProviderResourceMapper,
    @Inject private val passkeyMapper: PasskeyResourceMapper,
    @Inject private val interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil
) {

    @Operation(
        description = "Retrieve the sign-in step: the methods the end-user can sign in with. An end-user " +
            "re-authenticating is offered only the methods of the user they must prove, and is told which " +
            "provider the session will then link to it, if any. " + FLOW_OFF_STEP_GET_DESCRIPTION + " " +
            FLOW_FAILURE_DESCRIPTION,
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
        return interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenRunAndRedirect(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            route = InteractiveFlowRoute.SIGN_IN,
            run = { session, flow, current ->
                // A step served beside the sign-in, or the sign-up it serves where the flow has no sign-up page,
                // presents no sign-in page of its own: the page is the one any account may go through.
                val signIn = current.page as? InteractiveFlowStepPage.SignIn ?: SIGN_IN_ANY_ACCOUNT
                buildSignInConfiguration(session, flow, current, signIn, locale, authentication.stateOrNull)
            },
            mapResultToResource = { it },
            mapRedirectUriToResource = { SignInFlowResource(redirectUrl = it.toString()) }
        )
    }

    private suspend fun buildSignInConfiguration(
        session: OnGoingInteractiveFlowSession,
        flow: InteractiveFlow,
        current: InteractiveFlowCurrentStep,
        signIn: InteractiveFlowStepPage.SignIn,
        locale: Locale,
        state: String?
    ): SignInFlowResource {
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
            ?.let { providerResourceMapper.toResources(it, session) }

        val signUpRedirectUrl = if (signIn.signUpAllowed && authorizationManager.isSignUpOffered(session, flow)) {
            pageUriMapper.getSignUpRedirectUri(session, flow)?.toString()
        } else null

        // The sign-up it serves is an invitation's, which reaches no existing account, and a reset would sign one in.
        val resetPasswordRedirectUrl = if (
            signIn.passwordResetAllowed &&
            current.step != InteractiveFlowStep.SIGN_UP &&
            passwordResetManager.isOffered(flow)
        ) {
            pageUriMapper.getResetPasswordRedirectUriOrNull(session, flow)?.toString()
        } else null

        val passkey = signInManager.getPasskeyRequestOptionsOrNull(session, reauthUser)
            ?.let(passkeyMapper::toResource)

        // A re-authenticating account with no offerable method (no password set, no passkey, its providers disabled
        // or unlinked) would otherwise be served an empty sign-in page with no way to prove ownership — fail the
        // flow with a clear error instead of stranding the end-user on a dead-end step.
        if (reauthUser != null && password == null && providers == null && passkey == null) {
            throw businessExceptionOf(
                "flow.reauthentication.no_method",
                "description.flow.reauthentication.no_method"
            )
        }

        return SignInFlowResource(
            password = password,
            providers = providers,
            passkey = passkey,
            linkProvider = reauthUser?.let { getLinkProviderOrNull(session, enabledProviders) },
            signUpRedirectUrl = signUpRedirectUrl,
            resetPasswordRedirectUrl = resetPasswordRedirectUrl,
            cancelUrl = pageUriMapper.getCancelUriOrNull(session, state)?.toString(),
            // The step the page is served for: the one presenting it, or the sign-in it is served as otherwise.
            backUrl = interactiveAuthFlowSessionControllerUtil.getBackUrlOrNull(
                session = session,
                current = current,
                state = state,
                from = current.takeIf { it.page is InteractiveFlowStepPage.SignIn }?.step
                    ?: InteractiveFlowStep.SIGN_IN
            )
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

    @Operation(
        description = "Sign the end-user in with a login and a password. An end-user re-authenticating must " +
            "sign in as the user they must prove. " + FLOW_OFF_STEP_ACTION_DESCRIPTION + " " +
            FLOW_FAILURE_DESCRIPTION,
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
        interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenUpdateAndRedirect(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            route = InteractiveFlowRoute.SIGN_IN,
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

    @Operation(
        description = "Sign the end-user in with the passkey the browser answered with. The passkey names the user, " +
            "so no identifier is sent, and it passes the MFA challenge too. An end-user re-authenticating must sign " +
            "in as the user they must prove. " + FLOW_OFF_STEP_ACTION_DESCRIPTION + " " + FLOW_FAILURE_DESCRIPTION,
        responses = [
            ApiResponse(
                responseCode = "200",
                description = FLOW_REDIRECT_RESPONSE_DESCRIPTION,
                useReturnTypeSchema = true
            ),
            ApiResponse(
                responseCode = "400",
                description = FLOW_STATE_BAD_REQUEST_DESCRIPTION +
                    "\n- `flow.passkey.disabled`: `mfa.passkey.enabled` is not `true` in the configuration.\n" +
                    "- `flow.passkey.sign_in.invalid`: the passkey is not one this server holds for an enabled " +
                    "user, or its signature does not verify: it was used from a page outside the flow, without user " +
                    "verification, or for another challenge.\n" +
                    "- `flow.reauthentication.wrong_account`: the end-user is re-authenticating, and the passkey is " +
                    "another user's.\n" +
                    BODY_BAD_REQUEST_DESCRIPTION
            ),
            ApiResponse(responseCode = "401", description = FLOW_HEADER_STATE_UNAUTHORIZED_DESCRIPTION),
            ApiResponse(responseCode = "413", description = BODY_TOO_LARGE_RESPONSE_DESCRIPTION)
        ],
        tags = ["flow"]
    )
    @Post("/passkey")
    suspend fun signInWithPasskey(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest,
        @Body inputResource: PasskeyAssertionInputResource
    ): SimpleFlowResource =
        interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenUpdateAndRedirect(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            route = InteractiveFlowRoute.SIGN_IN,
            update = { session, _, current ->
                val assertion = passkeyMapper.toAssertionOrNull(inputResource)
                    ?: throw recoverableBusinessExceptionOf(
                        detailsId = "flow.passkey.sign_in.invalid",
                        descriptionId = "description.flow.passkey.sign_in.invalid"
                    )
                signInManager.signInWithPasskey(
                    session = session,
                    current = current,
                    assertion = assertion,
                    observedRequest = observedRequest
                )
            },
            mapRedirectUriToResource = { redirectUri -> SimpleFlowResource(redirectUri.toString()) }
        )
}
