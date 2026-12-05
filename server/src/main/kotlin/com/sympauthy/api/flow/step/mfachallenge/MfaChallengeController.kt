package com.sympauthy.api.flow.step.mfachallenge

import com.sympauthy.api.FLOW_SURFACE
import com.sympauthy.api.filter.ObservedRequestFilter.Companion.OBSERVED_REQUEST
import com.sympauthy.api.flow.resource.MfaFlowResource
import com.sympauthy.api.flow.resource.MfaMethodResource
import com.sympauthy.api.flow.util.FLOW_OFF_STEP_GET_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_QUERY_STATE_UNAUTHORIZED_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_SIGNED_IN_SESSION_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_STATE_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.flow.util.InteractiveFlowRoute
import com.sympauthy.api.mapper.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.api.util.TemporarilyUnavailableResponse
import com.sympauthy.business.flow.mfa.model.MfaAutoRedirect
import com.sympauthy.business.flow.mfa.model.MfaMethodSelection
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.step.mfachallenge.manager.MfaChallengeInteractiveFlowStepManager
import com.sympauthy.business.securitycontext.model.ObservedRequest
import com.sympauthy.platform.util.wireName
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
            "the challenge of the one they hold. The challenge cannot be skipped. " + FLOW_OFF_STEP_GET_DESCRIPTION,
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
        interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionWithUserThenRunOrRedirect(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            route = InteractiveFlowRoute.MFA_CHALLENGE,
            run = { session, flow, user, current ->
                when (val result = mfaChallengeManager.getChallengeRoutingResult(user)) {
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
