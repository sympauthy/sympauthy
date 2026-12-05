package com.sympauthy.api.flow.step.mfaenrollment

import com.sympauthy.api.FLOW_SURFACE
import com.sympauthy.api.filter.ObservedRequestFilter.Companion.OBSERVED_REQUEST
import com.sympauthy.api.flow.resource.MfaFlowResource
import com.sympauthy.api.flow.resource.MfaMethodResource
import com.sympauthy.api.flow.util.FLOW_FAILURE_SEE_OTHER_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_OFF_STEP_GET_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_OFF_STEP_SEE_OTHER_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_QUERY_STATE_UNAUTHORIZED_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_SEE_OTHER_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_SIGNED_IN_SESSION_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_STATE_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.flow.util.InteractiveFlowRoute
import com.sympauthy.api.mapper.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.api.util.TemporarilyUnavailableResponse
import com.sympauthy.business.flow.mfa.model.MfaAutoRedirect
import com.sympauthy.business.flow.mfa.model.MfaMethodSelection
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.step.mfaenrollment.manager.MfaEnrollmentInteractiveFlowStepManager
import com.sympauthy.business.securitycontext.model.ObservedRequest
import com.sympauthy.platform.util.wireName
import com.sympauthy.security.SecurityRule.HAS_STATE
import com.sympauthy.security.stateOrNull
import io.micronaut.http.HttpResponse
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.RequestAttribute
import io.micronaut.security.annotation.Secured
import io.micronaut.security.authentication.Authentication
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import jakarta.inject.Inject

/**
 * Controller owning the MFA enrollment steps of an interactive flow (secured by the session state):
 * - the enrollment method-selection step (choose the method to enroll, and skip when optional).
 * - skipping an optional enrollment offered during a flow.
 */
@TemporarilyUnavailableResponse
@Secured(HAS_STATE)
@Controller(MfaEnrollmentController.MFA_ENROLLMENT_ENDPOINT)
class MfaEnrollmentController(
    @Inject private val mfaEnrollmentManager: MfaEnrollmentInteractiveFlowStepManager,
    @Inject private val pageUriMapper: InteractiveFlowStepPageUriMapper,
    @Inject private val interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil,
) {

    @Operation(
        description = "Retrieve the MFA enrollment step: the MFA methods the end-user can enroll, and " +
            "`skip_redirect_url` when the enrollment is optional. When it is not, the response carries only " +
            "`redirect_url`, leading to the enrollment of the one MFA method to enroll. " +
            FLOW_OFF_STEP_GET_DESCRIPTION,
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
    suspend fun getEnrollmentSelection(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest
    ): MfaFlowResource =
        interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionWithUserThenRunOrRedirect(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            route = InteractiveFlowRoute.MFA_ENROLLMENT,
            run = { session, flow, _, current ->
                when (val result = mfaEnrollmentManager.getEnrollmentRoutingResult(session)) {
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
                            session, current, authentication.stateOrNull, InteractiveFlowStep.MFA_ENROLLMENT
                        ),
                        skipRedirectUrl = if (result.skippable) {
                            pageUriMapper.getMfaSkipUri(session, MFA_ENROLLMENT_SKIP_ENDPOINT).toString()
                        } else null
                    )
                }
            },
            mapRedirectUriToResource = { MfaFlowResource(redirectUrl = it.toString()) }
        )

    @Operation(
        description = "Skip the optional MFA enrollment and continue the flow, following " +
            "`skip_redirect_url`. " + FLOW_OFF_STEP_SEE_OTHER_DESCRIPTION + " " + FLOW_FAILURE_SEE_OTHER_DESCRIPTION,
        responses = [
            ApiResponse(responseCode = "303", description = FLOW_SEE_OTHER_DESCRIPTION),
            ApiResponse(responseCode = "400", description = FLOW_STATE_BAD_REQUEST_DESCRIPTION),
            ApiResponse(responseCode = "401", description = FLOW_QUERY_STATE_UNAUTHORIZED_DESCRIPTION)
        ],
        tags = ["flow"]
    )
    @Get("/skip")
    suspend fun skipEnrollment(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest
    ): HttpResponse<*> =
        interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenUpdateAndRedirect(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            route = InteractiveFlowRoute.MFA_ENROLLMENT,
            update = { session, _, _ ->
                mfaEnrollmentManager.skipMfa(session)
            },
            mapRedirectUriToResource = { redirectUri -> HttpResponse.seeOther<Any>(redirectUri) }
        )

    companion object {
        const val MFA_ENROLLMENT_ENDPOINT = "$FLOW_SURFACE/mfa/enrollment"
        const val MFA_ENROLLMENT_SKIP_ENDPOINT = "$MFA_ENROLLMENT_ENDPOINT/skip"
    }
}
