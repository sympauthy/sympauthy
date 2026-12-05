package com.sympauthy.api.flow.step.claims

import com.sympauthy.api.FLOW_SURFACE
import com.sympauthy.api.filter.ObservedRequestFilter.Companion.OBSERVED_REQUEST
import com.sympauthy.api.flow.resource.SimpleFlowResource
import com.sympauthy.api.flow.util.FLOW_FAILURE_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_HEADER_STATE_UNAUTHORIZED_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_OFF_STEP_ACTION_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_OFF_STEP_GET_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_QUERY_STATE_UNAUTHORIZED_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_REDIRECT_RESPONSE_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_STATE_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.flow.util.InteractiveFlowRoute
import com.sympauthy.api.mapper.CollectedClaimUpdateMapper
import com.sympauthy.api.mapper.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.util.BODY_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.util.BODY_TOO_LARGE_RESPONSE_DESCRIPTION
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.api.util.TemporarilyUnavailableResponse
import com.sympauthy.business.claim.manager.ConsentAwareCollectedClaimManager
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.step.claims.manager.ClaimsInteractiveFlowStepManager
import com.sympauthy.business.provider.manager.ProviderClaimsManager
import com.sympauthy.business.securitycontext.model.ObservedRequest
import com.sympauthy.platform.util.orDefault
import com.sympauthy.security.SecurityRule.HAS_STATE
import com.sympauthy.security.stateOrNull
import io.micronaut.http.HttpRequest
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
@Controller("$FLOW_SURFACE/claims")
class ClaimsController(
    @Inject private val claimsManager: ClaimsInteractiveFlowStepManager,
    @Inject private val consentAwareCollectedClaimManager: ConsentAwareCollectedClaimManager,
    @Inject private val providerClaimsManager: ProviderClaimsManager,
    @Inject private val claimsMapper: ClaimsResourceMapper,
    @Inject private val pageUriMapper: InteractiveFlowStepPageUriMapper,
    @Inject private val collectedClaimUpdateMapper: CollectedClaimUpdateMapper,
    @Inject private val interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil,
) {

    @Operation(
        description = "Retrieve the claims step: the claims the flow collects from the end-user, each with the " +
            "value the user holds and one a provider or the invitation suggests. It leaves out identifier " +
            "claims, and claims outside the scopes the end-user consented to. When there is no claim to " +
            "collect, the response carries only `redirect_url`. " + FLOW_OFF_STEP_GET_DESCRIPTION + " " +
            FLOW_FAILURE_DESCRIPTION,
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The claims to collect, or the `redirect_url` to send the browser to instead.",
                useReturnTypeSchema = true
            ),
            ApiResponse(responseCode = "400", description = FLOW_STATE_BAD_REQUEST_DESCRIPTION),
            ApiResponse(responseCode = "401", description = FLOW_QUERY_STATE_UNAUTHORIZED_DESCRIPTION)
        ],
        tags = ["flow"]
    )
    @Get
    suspend fun getCollectableClaims(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest,
        httpRequest: HttpRequest<*>
    ): ClaimsFlowResource {
        val locale = httpRequest.locale.orDefault()
        return interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenRunAndRedirect(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            route = InteractiveFlowRoute.CLAIMS,
            run = { session, _, current ->
                val collectableClaims = claimsManager.listCollectableClaims(session)
                if (collectableClaims.isEmpty()) {
                    null
                } else {
                    val invitationClaims = claimsManager.listInvitationClaims(session, collectableClaims)
                    val collectedClaims = consentAwareCollectedClaimManager.findBySession(session)
                    val providerUserInfoList = session.userId?.let {
                        providerClaimsManager.findByUserId(it)
                    } ?: emptyList()
                    claimsMapper.toResource(
                        collectableClaims = collectableClaims,
                        collectedClaims = collectedClaims,
                        providerUserInfoList = providerUserInfoList,
                        cancelUrl = pageUriMapper.getCancelUriOrNull(session, authentication.stateOrNull)?.toString(),
                        backUrl = interactiveAuthFlowSessionControllerUtil.getBackUrlOrNull(
                            session, current, authentication.stateOrNull, InteractiveFlowStep.CLAIMS
                        ),
                        locale = locale,
                        lockedClaims = invitationClaims.lockedClaims,
                        proposedClaims = invitationClaims.proposedClaims
                    )
                }
            },
            mapResultToResource = { it },
            mapRedirectUriToResource = { claimsMapper.toResource(it) },
        )
    }

    @Operation(
        description = "Save the claim values the end-user entered on the claims step. A value for a claim the " +
            "step does not collect is not saved. A `null` or empty value records that the end-user was asked " +
            "for the claim and gave none, and so does leaving out a claim the invitation the flow was " +
            "started with proposes a value for. " + FLOW_OFF_STEP_ACTION_DESCRIPTION + " " +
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
                    "\n- `flow.claims.invalid`: one or more values are refused, and `properties` holds the " +
                    "failure of each by claim identifier: `flow.claims.locked` where it is another value than the " +
                    "one a claim the step answers `locked` holds.\n" +
                    BODY_BAD_REQUEST_DESCRIPTION
            ),
            ApiResponse(responseCode = "401", description = FLOW_HEADER_STATE_UNAUTHORIZED_DESCRIPTION),
            ApiResponse(responseCode = "413", description = BODY_TOO_LARGE_RESPONSE_DESCRIPTION)
        ],
        tags = ["flow"]
    )
    @Post
    suspend fun collectClaims(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest,
        @Body inputResource: ClaimInputResource
    ): SimpleFlowResource =
        interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionWithUserThenUpdateAndRedirect(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            route = InteractiveFlowRoute.CLAIMS,
            update = { session, _, user ->
                claimsManager.collectClaims(session, user) { invitationClaims ->
                    collectedClaimUpdateMapper.toUpdates(
                        values = inputResource.claims,
                        lockedClaims = invitationClaims.lockedClaims,
                        proposedClaims = invitationClaims.proposedClaims
                    )
                }
            },
            mapRedirectUriToResource = { SimpleFlowResource(it.toString()) }
        )
}
