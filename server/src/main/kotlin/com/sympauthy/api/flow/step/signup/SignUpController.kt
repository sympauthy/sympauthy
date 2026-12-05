package com.sympauthy.api.flow.step.signup

import com.sympauthy.api.FLOW_SURFACE
import com.sympauthy.api.filter.ObservedRequestFilter.Companion.OBSERVED_REQUEST
import com.sympauthy.api.flow.mapper.CollectableClaimResourceMapper
import com.sympauthy.api.flow.mapper.PasswordRuleResourceMapper
import com.sympauthy.api.flow.resource.PasswordResource
import com.sympauthy.api.flow.resource.SimpleFlowResource
import com.sympauthy.api.flow.util.FLOW_FAILURE_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_HEADER_STATE_UNAUTHORIZED_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_QUERY_STATE_UNAUTHORIZED_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_REDIRECT_RESPONSE_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_STATE_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.mapper.CollectedClaimUpdateMapper
import com.sympauthy.api.mapper.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.util.BODY_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.util.BODY_TOO_LARGE_RESPONSE_DESCRIPTION
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.api.util.RETRY_AFTER_HEADER_DESCRIPTION
import com.sympauthy.api.util.TEMPORARILY_UNAVAILABLE_RESPONSE_DESCRIPTION
import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.acceptsAnyUser
import com.sympauthy.business.flow.model.establishingStepOrNull
import com.sympauthy.business.flow.step.signup.manager.SignUpInteractiveFlowStepManager
import com.sympauthy.business.flow.type.oauth2authorize.manager.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.password.manager.PasswordManager
import com.sympauthy.business.password.model.NormalizedPassword
import com.sympauthy.business.securitycontext.model.ObservedRequest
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
@Secured(HAS_STATE)
@Controller("$FLOW_SURFACE/sign-up")
class SignUpController(
    @Inject private val claimManager: ClaimManager,
    @Inject private val signUpManager: SignUpInteractiveFlowStepManager,
    @Inject private val passwordManager: PasswordManager,
    @Inject private val authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager,
    @Inject private val pageUriMapper: InteractiveFlowStepPageUriMapper,
    @Inject private val collectedClaimUpdateMapper: CollectedClaimUpdateMapper,
    @Inject private val collectableClaimResourceMapper: CollectableClaimResourceMapper,
    @Inject private val passwordRuleMapper: PasswordRuleResourceMapper,
    @Inject private val interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil
) {

    @Operation(
        description = "Retrieve the sign-up step: how the end-user can create a user. When the end-user is not " +
            "expected to sign up, for example once signed in or when the client's audience does not allow " +
            "signing up, the response carries only `redirect_url`. " + FLOW_FAILURE_DESCRIPTION,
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
            run = { session, flow ->
                if (signUpApplies(session)) {
                    buildSignUpConfiguration(session, flow, locale, authentication.stateOrNull)
                } else {
                    null
                }
            },
            mapResultToResource = { it },
            mapRedirectUriToResource = { SignUpFlowResource(redirectUrl = it.toString()) }
        )
    }

    /**
     * The sign-up step applies while the [session] may still take any account and sign-up is allowed for the
     * audience of the client, whether the session establishes its account by signing up or the end-user followed
     * the link to this page from the sign-in step. When it does not apply, the end-user is redirected to the step
     * the session stands on.
     */
    private suspend fun signUpApplies(
        session: OnGoingInteractiveFlowSession
    ): Boolean {
        if (!session.acceptsAnyUser) {
            return false
        }
        return authorizationManager.isSignUpAllowed(session)
    }

    private suspend fun buildSignUpConfiguration(
        session: OnGoingInteractiveFlowSession,
        flow: InteractiveFlow,
        locale: Locale,
        state: String?
    ): SignUpFlowResource {
        val password = if (signUpManager.signUpEnabled) {
            val identifierClaims = claimManager.listIdentifierClaims()
            PasswordResource(
                identifierClaims = collectableClaimResourceMapper.toResources(
                    claims = identifierClaims,
                    locale = locale,
                    lockedClaims = authorizationManager.listLockedClaims(session, identifierClaims)
                ),
                passwordRules = passwordRuleMapper.toResources(passwordManager.getPasswordRules())
            )
        } else null
        // The page links back to the sign-in step it was reached from, where the session establishes its account
        // by signing in rather than by the sign-up an invitation sends the end-user to.
        val signInRedirectUrl = if (session.establishingStepOrNull == InteractiveFlowStep.SIGN_IN) {
            pageUriMapper.getSignInRedirectUri(session, flow).toString()
        } else null
        return SignUpFlowResource(
            password = password,
            signInRedirectUrl = signInRedirectUrl,
            cancelUrl = pageUriMapper.getCancelUriOrNull(session, state)?.toString()
        )
    }

    @Operation(
        description = "Create a user with the password and the identifier claims the end-user entered, and " +
            "sign the end-user in as that user. Any other claim in the request is not saved. An identifier " +
            "claim the step answers `locked` may be left out, or sent as its `value` in any case, and the user " +
            "holds its `value`; another value is refused. Where another user already holds that `value`, the " +
            "interactive flow session fails with `flow.sign_up.locked_claim_taken`. Once the end-user is signed " +
            "in, a repeated sign-up creates nothing. " + FLOW_FAILURE_DESCRIPTION,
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
            update = { session, _ ->
                // A session that can no longer take an account is answered by the sign-up's own no-op, so a
                // repeated post is not refused over a lock that only holds the account it already created.
                val lockedClaims = if (session.acceptsAnyUser) {
                    authorizationManager.listLockedClaims(session, claimManager.listIdentifierClaims())
                } else {
                    emptyList()
                }
                val updates = collectedClaimUpdateMapper.toUpdates(
                    values = inputResource.claims,
                    lockedClaims = lockedClaims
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
