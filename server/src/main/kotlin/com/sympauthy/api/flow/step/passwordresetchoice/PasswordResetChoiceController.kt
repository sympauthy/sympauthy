package com.sympauthy.api.flow.step.passwordresetchoice

import com.sympauthy.api.BODY_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.BODY_TOO_LARGE_RESPONSE_DESCRIPTION
import com.sympauthy.api.FLOW_SURFACE
import com.sympauthy.api.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.api.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.TemporarilyUnavailableResponse
import com.sympauthy.api.flow.FLOW_FAILURE_DESCRIPTION
import com.sympauthy.api.flow.FLOW_HEADER_STATE_UNAUTHORIZED_DESCRIPTION
import com.sympauthy.api.flow.FLOW_OFF_STEP_ACTION_DESCRIPTION
import com.sympauthy.api.flow.FLOW_OFF_STEP_GET_DESCRIPTION
import com.sympauthy.api.flow.FLOW_QUERY_STATE_UNAUTHORIZED_DESCRIPTION
import com.sympauthy.api.flow.FLOW_REDIRECT_RESPONSE_DESCRIPTION
import com.sympauthy.api.flow.FLOW_STATE_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.flow.InteractiveFlowRoute
import com.sympauthy.api.flow.PasswordRuleResourceMapper
import com.sympauthy.api.flow.SimpleFlowResource
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.step.passwordreset.PasswordResetInteractiveFlowStepManager
import com.sympauthy.business.flow.step.passwordresetchoice.PasswordResetChoiceInteractiveFlowStepManager
import com.sympauthy.business.password.NormalizedPassword
import com.sympauthy.business.password.PasswordManager
import com.sympauthy.business.securitycontext.ObservedRequest
import com.sympauthy.platform.telemetry.ObservedRequestFilter.Companion.OBSERVED_REQUEST
import com.sympauthy.security.SecurityRule.HAS_STATE
import com.sympauthy.security.stateOrNull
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
 * The new password page: the end-user, whose account a reset code proved, chooses its new password.
 */
@TemporarilyUnavailableResponse
@Controller("$FLOW_SURFACE/password-reset/password")
@Secured(HAS_STATE)
class PasswordResetChoiceController(
    @Inject private val passwordResetManager: PasswordResetInteractiveFlowStepManager,
    @Inject private val choiceManager: PasswordResetChoiceInteractiveFlowStepManager,
    @Inject private val passwordManager: PasswordManager,
    @Inject private val passwordRuleMapper: PasswordRuleResourceMapper,
    @Inject private val pageUriMapper: InteractiveFlowStepPageUriMapper,
    @Inject private val interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil
) {

    @Operation(
        description = "Retrieve the step where the end-user chooses the new password of the user a code proved. " +
            FLOW_OFF_STEP_GET_DESCRIPTION + " " + FLOW_FAILURE_DESCRIPTION,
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
    suspend fun getChoiceConfiguration(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest
    ): ResetPasswordChoiceFlowResource {
        val state = authentication.stateOrNull
        return interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenRunAndRedirect(
            state = state,
            observedRequest = observedRequest,
            route = InteractiveFlowRoute.PASSWORD_RESET_CHOICE,
            run = { session, flow, current ->
                passwordResetManager.checkOffered(session, flow)
                passwordResetManager.fetchPasswordResetOrNull(session)
                    ?.let {
                        ResetPasswordChoiceFlowResource(
                            login = it.login,
                            passwordRules = passwordRuleMapper.toResources(passwordManager.getPasswordRules()),
                            cancelUrl = pageUriMapper.getCancelUriOrNull(session, state)?.toString(),
                            backUrl = interactiveAuthFlowSessionControllerUtil.getBackUrlOrNull(
                                session, current, state, InteractiveFlowStep.PASSWORD_RESET_CHOICE
                            )
                        )
                    }
            },
            mapResultToResource = { it },
            mapRedirectUriToResource = { ResetPasswordChoiceFlowResource(redirectUrl = it.toString()) }
        )
    }

    @Operation(
        description = "Choose the new password of the user a code proved. It replaces every other password of the " +
            "user, and the grants they were issued under are revoked, once the interactive flow session " +
            "completes. " + FLOW_OFF_STEP_ACTION_DESCRIPTION + " " + FLOW_FAILURE_DESCRIPTION,
        responses = [
            ApiResponse(
                responseCode = "200",
                description = FLOW_REDIRECT_RESPONSE_DESCRIPTION,
                useReturnTypeSchema = true
            ),
            ApiResponse(
                responseCode = "400",
                description = FLOW_STATE_BAD_REQUEST_DESCRIPTION +
                    "\n- `flow.password.reset.missing_password`: `password` is absent or blank.\n" +
                    "- `flow.password.unpaired_surrogate`: `password` holds a UTF-16 surrogate that is not half " +
                    "of a pair.\n" +
                    "- `flow.password.unassigned_code_point`: `password` holds a character the Unicode version " +
                    "of this server does not assign.\n" +
                    "- `flow.password.too_many_combining_marks`: `password` holds more than " +
                    "${NormalizedPassword.MAX_COMBINING_MARKS_IN_A_ROW} combining marks in a row.\n" +
                    "- `flow.password.too_short`: `password` is shorter than its `min_length` rule.\n" +
                    "- `flow.password.too_long`: `password` is longer than its `max_length` rule.\n" +
                    BODY_BAD_REQUEST_DESCRIPTION
            ),
            ApiResponse(responseCode = "401", description = FLOW_HEADER_STATE_UNAUTHORIZED_DESCRIPTION),
            ApiResponse(responseCode = "413", description = BODY_TOO_LARGE_RESPONSE_DESCRIPTION)
        ],
        tags = ["flow"]
    )
    @Post
    suspend fun choosePassword(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest,
        @Body inputResource: ResetPasswordChoiceInputResource
    ): SimpleFlowResource =
        interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenUpdateAndRedirect(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            route = InteractiveFlowRoute.PASSWORD_RESET_CHOICE,
            update = { session, flow, _ ->
                choiceManager.choosePassword(session, flow, inputResource.password)
            },
            mapRedirectUriToResource = { SimpleFlowResource(it.toString()) }
        )
}
