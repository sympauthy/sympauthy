package com.sympauthy.api.flow.step.consent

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
import com.sympauthy.api.flow.SimpleFlowResource
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.step.consent.ConsentInteractiveFlowStepManager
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
 * Drives the consent step of an authorization ([InteractiveFlowStep.CONSENT]): the end-user consents to the
 * consentable scopes the authorization asks for that they have not consented to yet. Declining is the end-user leaving
 * the flow through the step's `cancel_url`.
 */
@TemporarilyUnavailableResponse
@Controller("$FLOW_SURFACE/consent")
@Secured(HAS_STATE)
class ConsentController(
    @Inject private val consentStepManager: ConsentInteractiveFlowStepManager,
    @Inject private val pageUriMapper: InteractiveFlowStepPageUriMapper,
    @Inject private val interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil
) {

    @Operation(
        description = "Retrieve the consent step: the scopes the end-user is asked to consent to, all at once, for " +
            "the end-user to accept with `POST /api/v1/flow/consent` or decline by sending the browser to " +
            "`cancel_url`. " + FLOW_OFF_STEP_GET_DESCRIPTION + " " + FLOW_FAILURE_DESCRIPTION,
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The scopes to consent to, or the `redirect_url` to send the browser to instead.",
                useReturnTypeSchema = true
            ),
            ApiResponse(responseCode = "400", description = FLOW_STATE_BAD_REQUEST_DESCRIPTION),
            ApiResponse(responseCode = "401", description = FLOW_QUERY_STATE_UNAUTHORIZED_DESCRIPTION)
        ],
        tags = ["flow"]
    )
    @Get
    suspend fun getConsent(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest
    ): ConsentFlowResource =
        interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenRunAndRedirect(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            route = InteractiveFlowRoute.CONSENT,
            run = { session, _, current ->
                val page = current.page as? InteractiveFlowStepPage.Consent
                page?.let {
                    ConsentFlowResource(
                        scopes = it.scopes,
                        cancelUrl = pageUriMapper.getCancelUriOrNull(session, authentication.stateOrNull)?.toString(),
                        backUrl = interactiveAuthFlowSessionControllerUtil.getBackUrlOrNull(
                            session, current, authentication.stateOrNull, InteractiveFlowStep.CONSENT
                        )
                    )
                }
            },
            mapResultToResource = { it },
            mapRedirectUriToResource = { ConsentFlowResource(redirectUrl = it.toString()) }
        )

    @Operation(
        description = "Accept every scope the consent step asks the end-user about, sending the scopes the page " +
            "showed them. What is accepted is recorded in the end-user's consent only once the authorization " +
            "completes. " +
            FLOW_OFF_STEP_ACTION_DESCRIPTION + " " + FLOW_FAILURE_DESCRIPTION,
        responses = [
            ApiResponse(
                responseCode = "200",
                description = FLOW_REDIRECT_RESPONSE_DESCRIPTION,
                useReturnTypeSchema = true
            ),
            ApiResponse(responseCode = "400", description = FLOW_STATE_BAD_REQUEST_DESCRIPTION),
            ApiResponse(responseCode = "401", description = FLOW_HEADER_STATE_UNAUTHORIZED_DESCRIPTION)
        ],
        tags = ["flow"]
    )
    @Post
    suspend fun acceptConsent(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest,
        @Body inputResource: ConsentInputResource
    ): SimpleFlowResource =
        interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenUpdateAndRedirect(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            route = InteractiveFlowRoute.CONSENT,
            update = { session, _, current ->
                // The scopes the page asks about, read off the one reading of the step this request makes.
                val page = current.page as? InteractiveFlowStepPage.Consent
                page?.let { consentStepManager.markAccepted(session, it.scopes, inputResource.scopes) }
                session
            },
            mapRedirectUriToResource = { redirectUri -> SimpleFlowResource(redirectUri.toString()) }
        )
}
