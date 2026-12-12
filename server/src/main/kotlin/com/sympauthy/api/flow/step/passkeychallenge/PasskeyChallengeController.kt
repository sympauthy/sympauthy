package com.sympauthy.api.flow.step.passkeychallenge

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
import com.sympauthy.api.flow.FLOW_SIGNED_IN_SESSION_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.flow.FLOW_STATE_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.flow.InteractiveFlowRoute
import com.sympauthy.api.flow.PasskeyAssertionInputResource
import com.sympauthy.api.flow.PasskeyResourceMapper
import com.sympauthy.api.flow.SimpleFlowResource
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.step.passkeychallenge.PasskeyChallengeInteractiveFlowStepManager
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

@TemporarilyUnavailableResponse
@Secured(HAS_STATE)
@Controller("$FLOW_SURFACE/mfa/passkey")
class PasskeyChallengeController(
    @Inject private val challengeManager: PasskeyChallengeInteractiveFlowStepManager,
    @Inject private val passkeyMapper: PasskeyResourceMapper,
    @Inject private val pageUriMapper: InteractiveFlowStepPageUriMapper,
    @Inject private val interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil
) {

    @Operation(
        description = "Retrieve the MFA challenge step asking the end-user for one of their passkeys: what the " +
            "browser needs to ask for one of the passkeys of the user the end-user is signed in as. Every call " +
            "answers the same challenge until a passkey answers it. " + FLOW_OFF_STEP_GET_DESCRIPTION,
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The options asking for a passkey, or the `redirect_url` to send the browser to " +
                    "instead.",
                useReturnTypeSchema = true
            ),
            ApiResponse(
                responseCode = "400",
                description = FLOW_STATE_BAD_REQUEST_DESCRIPTION + FLOW_SIGNED_IN_SESSION_BAD_REQUEST_DESCRIPTION +
                    "\n- `flow.passkey.disabled`: `mfa.passkey.enabled` is not `true` in the configuration."
            ),
            ApiResponse(responseCode = "401", description = FLOW_QUERY_STATE_UNAUTHORIZED_DESCRIPTION)
        ],
        tags = ["flow"]
    )
    @Get
    suspend fun getChallenge(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest
    ): PasskeyChallengeFlowResource =
        interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionWithUserThenRunOrRedirect(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            route = InteractiveFlowRoute.PASSKEY_CHALLENGE,
            run = { session, _, user, current ->
                PasskeyChallengeFlowResource(
                    passkey = passkeyMapper.toResource(challengeManager.getRequestOptions(session, user)),
                    cancelUrl = pageUriMapper.getCancelUriOrNull(session, authentication.stateOrNull)?.toString(),
                    backUrl = interactiveAuthFlowSessionControllerUtil.getBackUrlOrNull(
                        session, current, authentication.stateOrNull, InteractiveFlowStep.PASSKEY_CHALLENGE
                    )
                )
            },
            mapRedirectUriToResource = { PasskeyChallengeFlowResource(redirectUrl = it.toString()) }
        )

    @Operation(
        description = "Pass the MFA challenge with the passkey the browser answered with. " +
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
                    "\n- `flow.passkey.disabled`: `mfa.passkey.enabled` is not `true` in the configuration.\n" +
                    "- `flow.passkey.challenge.invalid`: the passkey is not one of the user's, or its signature " +
                    "does not verify: it was used from a page outside the flow, without user verification, or for " +
                    "another challenge.\n" +
                    BODY_BAD_REQUEST_DESCRIPTION
            ),
            ApiResponse(responseCode = "401", description = FLOW_HEADER_STATE_UNAUTHORIZED_DESCRIPTION),
            ApiResponse(responseCode = "413", description = BODY_TOO_LARGE_RESPONSE_DESCRIPTION)
        ],
        tags = ["flow"]
    )
    @Post
    suspend fun submitChallenge(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest,
        @Body inputResource: PasskeyAssertionInputResource
    ): SimpleFlowResource =
        interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionWithUserThenUpdateAndRedirect(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            route = InteractiveFlowRoute.PASSKEY_CHALLENGE,
            update = { session, _, user ->
                val assertion = passkeyMapper.toAssertionOrNull(inputResource)
                    ?: throw recoverableBusinessExceptionOf(
                        detailsId = "flow.passkey.challenge.invalid",
                        descriptionId = "description.flow.passkey.challenge.invalid"
                    )
                challengeManager.validatePasskeyChallenge(session, user, assertion)
            },
            mapRedirectUriToResource = { redirectUri -> SimpleFlowResource(redirectUri.toString()) }
        )
}
