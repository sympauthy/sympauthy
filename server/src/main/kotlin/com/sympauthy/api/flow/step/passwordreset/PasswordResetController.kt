package com.sympauthy.api.flow.step.passwordreset

import com.sympauthy.api.FLOW_SURFACE
import com.sympauthy.api.filter.ObservedRequestFilter.Companion.OBSERVED_REQUEST
import com.sympauthy.api.flow.mapper.CollectableClaimResourceMapper
import com.sympauthy.api.flow.resource.SimpleFlowResource
import com.sympauthy.api.flow.util.FLOW_FAILURE_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_HEADER_STATE_UNAUTHORIZED_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_OFF_STEP_ACTION_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_OFF_STEP_GET_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_QUERY_STATE_UNAUTHORIZED_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_REDIRECT_RESPONSE_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_STATE_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.flow.util.InteractiveFlowRoute
import com.sympauthy.api.mapper.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.util.BODY_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.util.BODY_TOO_LARGE_RESPONSE_DESCRIPTION
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.api.util.TemporarilyUnavailableResponse
import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.step.passwordreset.manager.PasswordResetInteractiveFlowStepManager
import com.sympauthy.business.securitycontext.model.ObservedRequest
import com.sympauthy.platform.util.orDefault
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

/**
 * The reset page, which the sign-in page links to: the end-user asks to reset a forgotten password for a login, which
 * puts the reset's steps in front of the sign-in.
 */
@TemporarilyUnavailableResponse
@Controller("$FLOW_SURFACE/password-reset")
@Secured(HAS_STATE)
class PasswordResetController(
    @Inject private val claimManager: ClaimManager,
    @Inject private val passwordResetManager: PasswordResetInteractiveFlowStepManager,
    @Inject private val collectableClaimResourceMapper: CollectableClaimResourceMapper,
    @Inject private val pageUriMapper: InteractiveFlowStepPageUriMapper,
    @Inject private val interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil
) {

    @Operation(
        description = "Retrieve the step where the end-user asks to reset a forgotten password: the identifier " +
            "claims whose value is a login. " + FLOW_OFF_STEP_GET_DESCRIPTION + " " + FLOW_FAILURE_DESCRIPTION,
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The configuration of the step, or the `redirect_url` to send the browser to instead.",
                useReturnTypeSchema = true
            ),
            ApiResponse(responseCode = "400", description = FLOW_STATE_BAD_REQUEST_DESCRIPTION),
            ApiResponse(responseCode = "401", description = FLOW_QUERY_STATE_UNAUTHORIZED_DESCRIPTION)
        ],
        tags = ["flow"]
    )
    @Get
    suspend fun getResetPasswordConfiguration(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest,
        httpRequest: HttpRequest<*>
    ): ResetPasswordFlowResource {
        val locale = httpRequest.locale.orDefault()
        val state = authentication.stateOrNull
        return interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenRunAndRedirect(
            state = state,
            observedRequest = observedRequest,
            route = InteractiveFlowRoute.PASSWORD_RESET,
            run = { session, flow, current ->
                passwordResetManager.checkOffered(flow)
                ResetPasswordFlowResource(
                    identifierClaims = collectableClaimResourceMapper.toResources(
                        claimManager.listIdentifierClaims(), locale
                    ),
                    cancelUrl = pageUriMapper.getCancelUriOrNull(session, state)?.toString(),
                    backUrl = interactiveAuthFlowSessionControllerUtil.getBackUrlOrNull(
                        session, current, state, InteractiveFlowStep.PASSWORD_RESET
                    )
                )
            },
            mapResultToResource = { it },
            mapRedirectUriToResource = { ResetPasswordFlowResource(redirectUrl = it.toString()) }
        )
    }

    @Operation(
        description = "Ask to reset the password of the user holding a login. The end-user is sent to the step " +
            "entering a code whether or not a user holds the login: a code is sent only to the verified email " +
            "address of an enabled user holding a password. " + FLOW_OFF_STEP_ACTION_DESCRIPTION + " " +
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
                    "\n- `flow.password.reset.missing_login`: `login` is absent or blank.\n" +
                    BODY_BAD_REQUEST_DESCRIPTION
            ),
            ApiResponse(responseCode = "401", description = FLOW_HEADER_STATE_UNAUTHORIZED_DESCRIPTION),
            ApiResponse(responseCode = "413", description = BODY_TOO_LARGE_RESPONSE_DESCRIPTION)
        ],
        tags = ["flow"]
    )
    @Post
    suspend fun requestCode(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest,
        @Body inputResource: ResetPasswordInputResource
    ): SimpleFlowResource =
        interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenUpdateAndRedirect(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            route = InteractiveFlowRoute.PASSWORD_RESET,
            update = { session, flow, _ -> passwordResetManager.requestCode(session, flow, inputResource.login) },
            mapRedirectUriToResource = { SimpleFlowResource(it.toString()) }
        )
}
