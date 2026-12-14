package com.sympauthy.api.flow

import com.sympauthy.api.BODY_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.BODY_TOO_LARGE_RESPONSE_DESCRIPTION
import com.sympauthy.api.FLOW_SURFACE
import com.sympauthy.api.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.api.TemporarilyUnavailableResponse
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.securitycontext.ObservedRequest
import com.sympauthy.platform.telemetry.ObservedRequestFilter.Companion.OBSERVED_REQUEST
import com.sympauthy.security.SecurityRule.HAS_STATE
import com.sympauthy.security.stateOrNull
import io.micronaut.http.annotation.Body
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.Patch
import io.micronaut.http.annotation.RequestAttribute
import io.micronaut.security.annotation.Secured
import io.micronaut.security.authentication.Authentication
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import jakarta.inject.Inject

@TemporarilyUnavailableResponse
@Secured(HAS_STATE)
@Controller("$FLOW_SURFACE/context")
class ContextController(
    @Inject private val interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil,
    @Inject private val sessionContextResourceMapper: SessionContextResourceMapper,
    @Inject private val sessionManager: InteractiveFlowSessionManager,
) {

    @Operation(
        description = "Retrieve what frames every step of the interactive flow session: the client it was started " +
            "for, the languages the end-user prefers, and what the UI said of the browser it runs in. It answers " +
            "whatever the interactive flow session has become — running, completed, cancelled, expired or failed — " +
            "and never with a `redirect_url`. A " +
            "`state` that resolves to no interactive flow session is answered with an empty object.",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "What frames every step of the interactive flow session.",
                useReturnTypeSchema = true
            ),
            ApiResponse(responseCode = "401", description = FLOW_QUERY_STATE_UNAUTHORIZED_DESCRIPTION)
        ],
        tags = ["flow"]
    )
    @Get
    suspend fun getContext(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest
    ): SessionContextResource {
        val session = interactiveAuthFlowSessionControllerUtil.fetchSessionOrNull(
            state = authentication.stateOrNull,
            observedRequest = observedRequest
        )
        return sessionContextResourceMapper.toResource(session)
    }

    @Operation(
        description = "Update what the UI says of the browser it runs in, which every step still to be decided " +
            "reads: where `passkey` is `false`, no passkey is offered, and where the user holds no other MFA method " +
            "it may use there, the interactive flow session fails with `flow.mfa.no_method_for_browser`. It is " +
            "sent once per interactive flow session, before the first step is drawn. A UI that never sends it is " +
            "taken to run in a browser that can use a passkey. It answers whatever step the interactive flow " +
            "session stands on, and never with a `redirect_url`.",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "What frames every step of the interactive flow session, as it now stands.",
                useReturnTypeSchema = true
            ),
            ApiResponse(
                responseCode = "400",
                description = FLOW_STATE_BAD_REQUEST_DESCRIPTION + FLOW_ONGOING_SESSION_BAD_REQUEST_DESCRIPTION +
                    "\n" + BODY_BAD_REQUEST_DESCRIPTION
            ),
            ApiResponse(responseCode = "401", description = FLOW_HEADER_STATE_UNAUTHORIZED_DESCRIPTION),
            ApiResponse(responseCode = "413", description = BODY_TOO_LARGE_RESPONSE_DESCRIPTION)
        ],
        tags = ["flow"]
    )
    @Patch
    suspend fun updateContext(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest,
        @Body inputResource: SessionContextInputResource
    ): SessionContextResource {
        val session = interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenRun(
            state = authentication.stateOrNull,
            observedRequest = observedRequest
        ) { session, _ ->
            inputResource.passkey?.let { sessionManager.setPasskeyUsable(session, it) } ?: session
        }
        return sessionContextResourceMapper.toResource(session)
    }
}
