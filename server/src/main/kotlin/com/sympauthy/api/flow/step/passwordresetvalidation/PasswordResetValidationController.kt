package com.sympauthy.api.flow.step.passwordresetvalidation

import com.sympauthy.api.FLOW_SURFACE
import com.sympauthy.api.filter.ObservedRequestFilter.Companion.OBSERVED_REQUEST
import com.sympauthy.api.flow.resource.SimpleFlowResource
import com.sympauthy.api.flow.util.FLOW_FAILURE_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_HEADER_STATE_UNAUTHORIZED_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_ONGOING_SESSION_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_QUERY_STATE_UNAUTHORIZED_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_REDIRECT_RESPONSE_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_STATE_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.mapper.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.util.BODY_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.util.BODY_TOO_LARGE_RESPONSE_DESCRIPTION
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.api.util.RETRY_AFTER_HEADER_DESCRIPTION
import com.sympauthy.api.util.TEMPORARILY_UNAVAILABLE_RESPONSE_DESCRIPTION
import com.sympauthy.business.flow.model.acceptsAnyUser
import com.sympauthy.business.flow.step.passwordreset.manager.PasswordResetInteractiveFlowStepManager
import com.sympauthy.business.flow.step.passwordresetvalidation.manager.PasswordResetValidationInteractiveFlowStepManager
import com.sympauthy.business.securitycontext.model.ObservedRequest
import com.sympauthy.business.validationcode.manager.ValidationCodeManager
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
 * The reset code page: the end-user enters the code a reset sent, or asks for it again.
 */
@ApiResponse(
    responseCode = "503",
    description = TEMPORARILY_UNAVAILABLE_RESPONSE_DESCRIPTION,
    headers = [
        Header(name = RETRY_AFTER, description = RETRY_AFTER_HEADER_DESCRIPTION, schema = Schema(type = "integer"))
    ]
)
@Controller("$FLOW_SURFACE/password-reset/validation")
@Secured(HAS_STATE)
class PasswordResetValidationController(
    @Inject private val passwordResetManager: PasswordResetInteractiveFlowStepManager,
    @Inject private val validationManager: PasswordResetValidationInteractiveFlowStepManager,
    @Inject private val validationCodeManager: ValidationCodeManager,
    @Inject private val pageUriMapper: InteractiveFlowStepPageUriMapper,
    @Inject private val interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil
) {

    @Operation(
        description = "Retrieve the step where the end-user enters the code sent to reset their password. Once the " +
            "code is entered, or when no reset was asked for, the response carries only `redirect_url`. " +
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
    suspend fun getValidationConfiguration(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest
    ): ResetPasswordValidationFlowResource {
        val state = authentication.stateOrNull
        return interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenRunAndRedirect(
            state = state,
            observedRequest = observedRequest,
            run = { session, flow ->
                passwordResetManager.checkOffered(flow)
                // Mirrors PasswordResetInteractiveFlowStepHandler: the code is entered until it proves the user.
                passwordResetManager.fetchPasswordResetOrNull(session)
                    ?.takeIf { it.codeProvenDate == null && session.acceptsAnyUser }
                    ?.let {
                        ResetPasswordValidationFlowResource(
                            login = it.login,
                            resendDate = passwordResetManager.getResendDate(it),
                            codeLength = validationCodeManager.validationCodeLength,
                            cancelUrl = pageUriMapper.getCancelUriOrNull(session, state)?.toString()
                        )
                    }
            },
            mapResultToResource = { it },
            mapRedirectUriToResource = { ResetPasswordValidationFlowResource(redirectUrl = it.toString()) }
        )
    }

    @Operation(
        description = "Prove the user whose password the end-user is resetting, with the code they entered. " +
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
                    "\n- `flow.password.reset.invalid_code`: `code` is absent, matches no code sent during this " +
                    "interactive flow session, or matches one that has expired. A code entered where no user holds " +
                    "the login is refused the same way.\n" +
                    BODY_BAD_REQUEST_DESCRIPTION
            ),
            ApiResponse(responseCode = "401", description = FLOW_HEADER_STATE_UNAUTHORIZED_DESCRIPTION),
            ApiResponse(responseCode = "413", description = BODY_TOO_LARGE_RESPONSE_DESCRIPTION)
        ],
        tags = ["flow"]
    )
    @Post
    suspend fun validateCode(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest,
        @Body inputResource: ResetPasswordValidationInputResource
    ): SimpleFlowResource =
        interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenUpdateAndRedirect(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            update = { session, flow ->
                validationManager.validateCode(session, flow, inputResource.code, observedRequest)
            },
            mapRedirectUriToResource = { SimpleFlowResource(it.toString()) }
        )

    @Operation(
        description = "Ask for a new code to reset a password. A code sent earlier in this interactive flow " +
            "session is still accepted until it expires. Nothing is asked for, and `resent` is `false`, before " +
            "`resend_date`, once the code has been entered, or when no reset was asked for. The answer is the " +
            "same whether or not a user holds the login.",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "Whether a new code was asked for, and when another can be.",
                useReturnTypeSchema = true
            ),
            ApiResponse(
                responseCode = "400",
                description = FLOW_STATE_BAD_REQUEST_DESCRIPTION + FLOW_ONGOING_SESSION_BAD_REQUEST_DESCRIPTION
            ),
            ApiResponse(responseCode = "401", description = FLOW_HEADER_STATE_UNAUTHORIZED_DESCRIPTION)
        ],
        tags = ["flow"]
    )
    @Post("/resend")
    suspend fun resendCode(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest
    ): ResendResetPasswordCodeResultResource =
        interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenRun(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            run = { session, flow ->
                val result = passwordResetManager.resendCode(session, flow)
                ResendResetPasswordCodeResultResource(
                    resent = result.resent,
                    resendDate = result.passwordReset?.let(passwordResetManager::getResendDate)
                )
            }
        )
}
