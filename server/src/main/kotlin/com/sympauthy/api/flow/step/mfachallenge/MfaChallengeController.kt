package com.sympauthy.api.flow.step.mfachallenge

import com.sympauthy.api.FLOW_SURFACE
import com.sympauthy.api.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.api.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.TemporarilyUnavailableResponse
import com.sympauthy.api.flow.FLOW_FAILURE_DESCRIPTION
import com.sympauthy.api.flow.FLOW_OFF_STEP_GET_DESCRIPTION
import com.sympauthy.api.flow.FLOW_QUERY_STATE_UNAUTHORIZED_DESCRIPTION
import com.sympauthy.api.flow.FLOW_SIGNED_IN_SESSION_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.flow.FLOW_STATE_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.flow.InteractiveFlowRoute
import com.sympauthy.api.flow.MfaFlowResource
import com.sympauthy.api.flow.MfaMethodResource
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.mfa.MfaAutoRedirect
import com.sympauthy.business.flow.mfa.MfaMethodSelection
import com.sympauthy.business.flow.mfa.MfaPassOver
import com.sympauthy.business.flow.step.mfachallenge.MfaChallengeInteractiveFlowStepManager
import com.sympauthy.business.securitycontext.ObservedRequest
import com.sympauthy.platform.telemetry.ObservedRequestFilter.Companion.OBSERVED_REQUEST
import com.sympauthy.platform.wireName
import com.sympauthy.security.SecurityRule.HAS_STATE
import com.sympauthy.security.stateOrNull
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.RequestAttribute
import io.micronaut.security.annotation.Secured
import io.micronaut.security.authentication.Authentication
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import jakarta.inject.Inject

@TemporarilyUnavailableResponse
@Secured(HAS_STATE)
@Controller("$FLOW_SURFACE/mfa/challenge")
class MfaChallengeController(
    @Inject private val mfaChallengeManager: MfaChallengeInteractiveFlowStepManager,
    @Inject private val pageUriMapper: InteractiveFlowStepPageUriMapper,
    @Inject private val interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil
) {

    @Operation(
        description = "Retrieve the MFA challenge step: the MFA methods the end-user can prove themselves with. " +
            "Unless the user has enrolled more than one, the response carries only `redirect_url`, leading to " +
            "the challenge of the one they hold. The challenge cannot be skipped. MFA methods the UI said its " +
            "browser cannot use are left out, and where they are all the user holds, the interactive flow session " +
            "fails with `flow.mfa.no_method_for_browser` and `redirect_url` leads to the error page. " +
            FLOW_OFF_STEP_GET_DESCRIPTION + " " + FLOW_FAILURE_DESCRIPTION,
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The MFA methods to choose between, or the `redirect_url` of the one method's step.",
                useReturnTypeSchema = true
            ),
            ApiResponse(
                responseCode = "400",
                description = FLOW_STATE_BAD_REQUEST_DESCRIPTION + FLOW_SIGNED_IN_SESSION_BAD_REQUEST_DESCRIPTION
            ),
            ApiResponse(responseCode = "401", description = FLOW_QUERY_STATE_UNAUTHORIZED_DESCRIPTION)
        ],
        tags = ["flow"]
    )
    @Get
    suspend fun getChallengeRedirect(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest
    ): MfaFlowResource =
        interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionWithUserThenRunOrMoveOn(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            route = InteractiveFlowRoute.MFA_CHALLENGE,
            run = { session, flow, user, current ->
                when (val result = mfaChallengeManager.getChallengeRoutingResult(session, user)) {
                    // A challenge is never passed over; there is nothing to draw, and the session is where it stands.
                    MfaPassOver -> null
                    is MfaAutoRedirect -> MfaFlowResource(
                        redirectUrl = pageUriMapper.toRedirectUri(session, flow, result.page).toString()
                    )
                    is MfaMethodSelection -> MfaFlowResource(
                        methods = result.methods.map {
                            MfaMethodResource(
                                method = it.type.wireName,
                                redirectUrl = pageUriMapper.toRedirectUri(session, flow, it.page).toString()
                            )
                        },
                        cancelUrl = pageUriMapper.getCancelUriOrNull(session, authentication.stateOrNull)?.toString(),
                        backUrl = interactiveAuthFlowSessionControllerUtil.getBackUrlOrNull(
                            session, current, authentication.stateOrNull, InteractiveFlowStep.MFA_CHALLENGE
                        )
                    )
                }
            },
            mapRedirectUriToResource = { MfaFlowResource(redirectUrl = it.toString()) }
        )
}
