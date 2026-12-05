package com.sympauthy.api.flow

import com.sympauthy.api.FLOW_SURFACE
import com.sympauthy.api.filter.ObservedRequestFilter.Companion.OBSERVED_REQUEST
import com.sympauthy.api.flow.mapper.SessionContextResourceMapper
import com.sympauthy.api.flow.resource.SessionContextResource
import com.sympauthy.api.flow.util.FLOW_QUERY_STATE_UNAUTHORIZED_DESCRIPTION
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.api.util.RETRY_AFTER_HEADER_DESCRIPTION
import com.sympauthy.api.util.TEMPORARILY_UNAVAILABLE_RESPONSE_DESCRIPTION
import com.sympauthy.business.securitycontext.model.ObservedRequest
import com.sympauthy.security.SecurityRule.HAS_STATE
import com.sympauthy.security.stateOrNull
import io.micronaut.http.HttpHeaders.RETRY_AFTER
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.RequestAttribute
import io.micronaut.security.annotation.Secured
import io.micronaut.security.authentication.Authentication
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import jakarta.inject.Inject

@ApiResponse(
    responseCode = "503",
    description = TEMPORARILY_UNAVAILABLE_RESPONSE_DESCRIPTION,
    headers = [
        Header(name = RETRY_AFTER, description = RETRY_AFTER_HEADER_DESCRIPTION, schema = Schema(type = "integer"))
    ]
)
@Secured(HAS_STATE)
@Controller("$FLOW_SURFACE/context")
class ContextController(
    @Inject private val interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil,
    @Inject private val sessionContextResourceMapper: SessionContextResourceMapper,
) {

    @Operation(
        description = "Retrieve what frames every step of the interactive flow session: the client it was started " +
            "for and the languages the end-user prefers. It answers whatever the interactive flow session has " +
            "become — running, completed, cancelled, expired or failed — and never with a `redirect_url`. A " +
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
}
