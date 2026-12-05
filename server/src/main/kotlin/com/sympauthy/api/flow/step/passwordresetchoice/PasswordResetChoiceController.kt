package com.sympauthy.api.flow.step.passwordresetchoice

import com.sympauthy.api.FLOW_SURFACE
import com.sympauthy.api.filter.ObservedRequestFilter.Companion.OBSERVED_REQUEST
import com.sympauthy.api.flow.mapper.PasswordRuleResourceMapper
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
import com.sympauthy.business.flow.step.passwordreset.manager.PasswordResetInteractiveFlowStepManager
import com.sympauthy.business.flow.step.passwordresetchoice.manager.PasswordResetChoiceInteractiveFlowStepManager
import com.sympauthy.business.password.manager.PasswordManager
import com.sympauthy.business.password.model.NormalizedPassword
import com.sympauthy.business.securitycontext.model.ObservedRequest
import com.sympauthy.security.SecurityRule.HAS_STATE
import com.sympauthy.security.stateOrNull
import io.micronaut.http.HttpHeaders.RETRY_AFTER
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

/**
 * The new password page: the end-user, whose account a reset code proved, chooses its new password.
 */
@ApiResponse(
    responseCode = "503",
    description = TEMPORARILY_UNAVAILABLE_RESPONSE_DESCRIPTION,
    headers = [
        Header(name = RETRY_AFTER, description = RETRY_AFTER_HEADER_DESCRIPTION, schema = Schema(type = "integer"))
    ]
)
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
            "Before the code is entered, or once a password is chosen, the response carries only `redirect_url`. " +
            FLOW_FAILURE_DESCRIPTION,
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
            run = { session, flow ->
                passwordResetManager.checkOffered(flow)
                // Mirrors PasswordResetInteractiveFlowStepHandler: chosen once, for the user the code proved.
                passwordResetManager.fetchPasswordResetOrNull(session)
                    ?.takeIf {
                        it.codeProvenDate != null && it.userId == session.userId && it.newPassword == null
                    }
                    ?.let {
                        ResetPasswordChoiceFlowResource(
                            login = it.login,
                            passwordRules = passwordRuleMapper.toResources(passwordManager.getPasswordRules()),
                            cancelUrl = pageUriMapper.getCancelUriOrNull(session, state)?.toString()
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
            "completes. " + FLOW_FAILURE_DESCRIPTION,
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
            update = { session, flow ->
                choiceManager.choosePassword(session, flow, inputResource.password)
            },
            mapRedirectUriToResource = { SimpleFlowResource(it.toString()) }
        )
}
