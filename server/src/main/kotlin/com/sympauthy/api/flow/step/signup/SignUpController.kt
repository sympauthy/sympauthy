package com.sympauthy.api.flow.step.signup

import com.sympauthy.api.BODY_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.BODY_TOO_LARGE_RESPONSE_DESCRIPTION
import com.sympauthy.api.CollectedClaimUpdateMapper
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
import com.sympauthy.api.flow.PasswordResource
import com.sympauthy.api.flow.PasswordRuleResourceMapper
import com.sympauthy.api.flow.ProviderResourceMapper
import com.sympauthy.api.flow.SimpleFlowResource
import com.sympauthy.business.claim.ClaimManager
import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.establishingStepOrNull
import com.sympauthy.business.flow.step.passwordreset.PasswordResetInteractiveFlowStepManager
import com.sympauthy.business.flow.step.signup.SignUpInteractiveFlowStepManager
import com.sympauthy.business.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2Authorize
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.password.NormalizedPassword
import com.sympauthy.business.password.PasswordManager
import com.sympauthy.business.provider.ProviderManager
import com.sympauthy.business.securitycontext.ObservedRequest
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
@Secured(HAS_STATE)
@Controller("$FLOW_SURFACE/sign-up")
class SignUpController(
    @Inject private val claimManager: ClaimManager,
    @Inject private val signUpManager: SignUpInteractiveFlowStepManager,
    @Inject private val passwordResetManager: PasswordResetInteractiveFlowStepManager,
    @Inject private val passwordManager: PasswordManager,
    @Inject private val providerManager: ProviderManager,
    @Inject private val authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager,
    @Inject private val pageUriMapper: InteractiveFlowStepPageUriMapper,
    @Inject private val collectedClaimUpdateMapper: CollectedClaimUpdateMapper,
    @Inject private val collectableClaimResourceMapper: CollectableClaimResourceMapper,
    @Inject private val passwordRuleMapper: PasswordRuleResourceMapper,
    @Inject private val providerResourceMapper: ProviderResourceMapper,
    @Inject private val interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil
) {

    @Operation(
        description = "Retrieve the sign-up step: how the end-user can create a user. When the client's audience " +
            "does not allow signing up, the response carries only `redirect_url`. " +
            FLOW_OFF_STEP_GET_DESCRIPTION + " " + FLOW_FAILURE_DESCRIPTION,
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The configuration of the sign-up step, or the `redirect_url` to send the browser " +
                    "to instead.",
                useReturnTypeSchema = true
            ),
            ApiResponse(responseCode = "400", description = FLOW_STATE_BAD_REQUEST_DESCRIPTION),
            ApiResponse(responseCode = "401", description = FLOW_QUERY_STATE_UNAUTHORIZED_DESCRIPTION)
        ],
        tags = ["flow"]
    )
    @Get
    suspend fun getSignUpConfiguration(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest,
        httpRequest: HttpRequest<*>
    ): SignUpFlowResource {
        val locale = httpRequest.locale.orDefault()
        return interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenRunAndRedirect(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            route = InteractiveFlowRoute.SIGN_UP,
            run = { session, flow, _ ->
                val oauth2 = authorizationManager.fetchOAuth2(session)
                // An invitation its audience no longer enables fails the session before anything else is answered:
                // where sign-up is off, the step the session stands on is this page.
                authorizationManager.checkInvitationEnabled(session, oauth2)
                // A sign-up the audience of the client does not allow is not offered, and the end-user is
                // redirected to the step the session stands on.
                if (authorizationManager.isSignUpAllowed(oauth2)) {
                    buildSignUpConfiguration(session, oauth2, flow, locale, authentication.stateOrNull)
                } else {
                    null
                }
            },
            mapResultToResource = { it },
            mapRedirectUriToResource = { SignUpFlowResource(redirectUrl = it.toString()) }
        )
    }

    private suspend fun buildSignUpConfiguration(
        session: OnGoingInteractiveFlowSession,
        oauth2: InteractiveFlowSessionTypeOAuth2Authorize,
        flow: InteractiveFlow,
        locale: Locale,
        state: String?
    ): SignUpFlowResource {
        val password = if (signUpManager.passwordSignUpEnabled) {
            val identifierClaims = claimManager.listIdentifierClaims()
            val invitationClaims = authorizationManager.listInvitationClaims(
                session = session,
                oauth2 = oauth2,
                claims = identifierClaims
            )
            PasswordResource(
                identifierClaims = collectableClaimResourceMapper.toResources(
                    claims = identifierClaims,
                    locale = locale,
                    lockedClaims = invitationClaims.lockedClaims,
                    proposedClaims = invitationClaims.proposedClaims
                ),
                passwordRules = passwordRuleMapper.toResources(passwordManager.getPasswordRules())
            )
        } else null
        val providers = providerManager.listEnabledProviders()
            .takeIf { it.isNotEmpty() }
            ?.let { providerResourceMapper.toResources(it, session) }
        // The page links back to the sign-in step it was reached from, where the session establishes its account
        // by signing in rather than by the sign-up an invitation sends the end-user to.
        val signInRedirectUrl = if (session.establishingStepOrNull == InteractiveFlowStep.SIGN_IN) {
            pageUriMapper.getSignInRedirectUri(session, flow).toString()
        } else null
        val resetPasswordRedirectUrl = if (passwordResetManager.isOffered(session, flow)) {
            pageUriMapper.getResetPasswordRedirectUriOrNull(session, flow)?.toString()
        } else null
        return SignUpFlowResource(
            password = password,
            providers = providers,
            signInRedirectUrl = signInRedirectUrl,
            resetPasswordRedirectUrl = resetPasswordRedirectUrl,
            cancelUrl = pageUriMapper.getCancelUriOrNull(session, state)?.toString()
        )
    }

    @Operation(
        description = "Create a user with the password and the identifier claims the end-user entered, and " +
            "sign the end-user in as that user. Any other claim in the request is not saved. An identifier " +
            "claim the step answers `locked` may be left out, or sent as its `value` in any case, and the user " +
            "holds its `value`; another value is refused. Where another user already holds that `value`, the " +
            "interactive flow session fails with `flow.sign_up.locked_claim_taken`. An identifier claim the step " +
            "answers with a `suggested_value` is held to what the end-user submits, like any other. " +
            FLOW_OFF_STEP_ACTION_DESCRIPTION + " " + FLOW_FAILURE_DESCRIPTION,
        responses = [
            ApiResponse(
                responseCode = "200",
                description = FLOW_REDIRECT_RESPONSE_DESCRIPTION,
                useReturnTypeSchema = true
            ),
            ApiResponse(
                responseCode = "400",
                description = FLOW_STATE_BAD_REQUEST_DESCRIPTION +
                    "\n- `flow.claims.invalid`: one or more claim values are refused, and `properties` holds the " +
                    "failure of each by claim identifier: `flow.claims.locked` where it is another value than the " +
                    "one an identifier claim is locked to.\n" +
                    "- `flow.sign_up.disabled`: the client's audience allows neither signing up nor invitations.\n" +
                    "- `flow.sign_up.invitation_required`: the client's audience allows signing up only with an " +
                    "invitation, and the flow was started without one.\n" +
                    "- `flow.password.sign_up.missing_claim`: an identifier claim has no value.\n" +
                    "- `flow.password.sign_up.missing_password`: `password` is absent or blank.\n" +
                    "- `flow.password.unpaired_surrogate`: `password` holds a UTF-16 surrogate that is not half " +
                    "of a pair.\n" +
                    "- `flow.password.unassigned_code_point`: `password` holds a character the Unicode version " +
                    "of this server does not assign.\n" +
                    "- `flow.password.too_many_combining_marks`: `password` holds more than " +
                    "${NormalizedPassword.MAX_COMBINING_MARKS_IN_A_ROW} combining marks in a row.\n" +
                    "- `flow.password.too_short`: `password` is shorter than its `min_length` rule.\n" +
                    "- `flow.password.too_long`: `password` is longer than its `max_length` rule.\n" +
                    "- `flow.password.sign_up.existing`: another user already holds one of the identifier claim " +
                    "values.\n" +
                    BODY_BAD_REQUEST_DESCRIPTION
            ),
            ApiResponse(responseCode = "401", description = FLOW_HEADER_STATE_UNAUTHORIZED_DESCRIPTION),
            ApiResponse(responseCode = "413", description = BODY_TOO_LARGE_RESPONSE_DESCRIPTION)
        ],
        tags = ["flow"]
    )
    @Post
    suspend fun signUp(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest,
        @Body inputResource: SignUpInputResource
    ): SimpleFlowResource =
        interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenUpdateAndRedirect(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            route = InteractiveFlowRoute.SIGN_UP,
            update = { session, _, _ ->
                val updates = collectedClaimUpdateMapper.toUpdates(
                    values = inputResource.claims,
                    lockedClaims = authorizationManager.listLockedClaims(session, claimManager.listIdentifierClaims())
                )
                signUpManager.signUpWithClaimsAndPassword(
                    session = session,
                    unfilteredUpdates = updates,
                    password = inputResource.password,
                    observedRequest = observedRequest
                )
            },
            mapRedirectUriToResource = { redirectUri -> SimpleFlowResource(redirectUri.toString()) }
        )
}
