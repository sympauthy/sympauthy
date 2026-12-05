package com.sympauthy.api.flow

import com.sympauthy.api.FLOW_SURFACE
import com.sympauthy.api.filter.ObservedRequestFilter.Companion.OBSERVED_REQUEST
import com.sympauthy.api.flow.resource.SimpleFlowResource
import com.sympauthy.api.flow.util.FLOW_FAILURE_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_HEADER_STATE_UNAUTHORIZED_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_REDIRECT_RESPONSE_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_STATE_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.api.util.TemporarilyUnavailableResponse
import com.sympauthy.business.flow.manager.InteractiveFlowBackManager
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.securitycontext.model.ObservedRequest
import com.sympauthy.platform.util.enumValueOfWireNameOrNull
import com.sympauthy.security.SecurityRule.HAS_STATE
import com.sympauthy.security.stateOrNull
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Post
import io.micronaut.http.annotation.QueryValue
import io.micronaut.http.annotation.RequestAttribute
import io.micronaut.security.annotation.Secured
import io.micronaut.security.authentication.Authentication
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.responses.ApiResponse
import jakarta.inject.Inject

/**
 * Lets a person go back to the page before the one they are on, from a page offering it: what they did on it is
 * undone on the session, and they are sent to it.
 */
@TemporarilyUnavailableResponse
@Secured(HAS_STATE)
@Controller(BackController.FLOW_BACK_ENDPOINT)
class BackController(
    @Inject private val backManager: InteractiveFlowBackManager,
    @Inject private val interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil
) {

    @Operation(
        description = "Go back to the step before the one the end-user is on, undoing what they did there: the " +
            "user they signed in to, the MFA method they passed, the password reset they asked for. A user " +
            "signed up in the interactive flow session is deleted. Every step offering it carries this URL as " +
            "`back_url`. Where the step it was issued on no longer offers it — the interactive flow session has " +
            "moved on since, from another tab or an earlier `POST` — nothing is undone, and `redirect_url` leads " +
            "to the step the interactive flow session stands on. " + FLOW_FAILURE_DESCRIPTION,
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
    suspend fun goBack(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest,
        @Parameter(
            description = "The step `back_url` was issued on, as `back_url` names it. A page sends `back_url` as " +
                "it was given, rather than building it. When absent, or naming no step, nothing is undone."
        )
        @QueryValue(PAGE_PARAMETER) page: String?
    ): SimpleFlowResource =
        interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionWithCurrentStepThenUpdateAndRedirect(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            update = { session, _, current ->
                enumValueOfWireNameOrNull<InteractiveFlowStep>(page)
                    ?.let { backManager.goBack(session, current, it) }
                    ?: session
            },
            mapRedirectUriToResource = { SimpleFlowResource(it.toString()) }
        )

    companion object {
        const val FLOW_BACK_ENDPOINT = "$FLOW_SURFACE/back"

        /**
         * The query parameter of `back_url` naming the step whose page it was issued on.
         */
        const val PAGE_PARAMETER = "page"
    }
}
