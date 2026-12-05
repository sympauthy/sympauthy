package com.sympauthy.api.flow

import com.sympauthy.api.FLOW_SURFACE
import com.sympauthy.api.filter.ObservedRequestFilter.Companion.OBSERVED_REQUEST
import com.sympauthy.api.flow.mapper.ClaimsResourceMapper
import com.sympauthy.api.flow.resource.ClaimInputResource
import com.sympauthy.api.flow.resource.ClaimsFlowResource
import com.sympauthy.api.flow.resource.SimpleFlowResource
import com.sympauthy.api.flow.util.FLOW_FAILURE_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_HEADER_STATE_UNAUTHORIZED_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_QUERY_STATE_UNAUTHORIZED_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_REDIRECT_RESPONSE_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_STATE_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.mapper.CollectedClaimUpdateMapper
import com.sympauthy.api.mapper.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.util.BODY_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.util.BODY_TOO_LARGE_RESPONSE_DESCRIPTION
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.business.claim.manager.ConsentAwareClaimManager
import com.sympauthy.business.claim.manager.ConsentAwareCollectedClaimManager
import com.sympauthy.business.flow.auth.manager.InteractiveAuthFlowSessionManager
import com.sympauthy.business.flow.mfa.manager.InteractiveFlowSessionMfaManager
import com.sympauthy.business.flow.oauth2.manager.InteractiveFlowSessionOAuth2Manager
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

@Secured(HAS_STATE)
@Controller("$FLOW_SURFACE/claims")
class ClaimsController(
    @Inject private val consentAwareClaimManager: ConsentAwareClaimManager,
    @Inject private val consentAwareCollectedClaimManager: ConsentAwareCollectedClaimManager,
    @Inject private val oauth2Manager: InteractiveFlowSessionOAuth2Manager,
    @Inject private val interactiveAuthFlowSessionManager: InteractiveAuthFlowSessionManager,
    @Inject private val mfaManager: InteractiveFlowSessionMfaManager,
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
            "collect, and while the end-user has yet to pass MFA, the response carries only `redirect_url`. " +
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
            run = { session, _ ->
                // The step shows the values the user holds, so nothing of it is served before the second factor that
                // user calls for is passed.
                if (mfaManager.isMfaPending(session)) return@fetchOnGoingSessionThenRunAndRedirect null
                val collectableClaims = consentAwareClaimManager.listClaimsCollectedInFlowBySession(session)
                if (collectableClaims.isEmpty()) {
                    null
                } else {
                    val invitationClaims = interactiveAuthFlowSessionManager.listInvitationClaims(
                        session, oauth2Manager.fetchOAuth2(session), collectableClaims
                    )
                    val collectedClaims = consentAwareCollectedClaimManager.findBySession(session)
                    val providerUserInfoList = session.userId?.let {
                        providerClaimsManager.findByUserId(it)
                    } ?: emptyList()
                    claimsMapper.toResource(
                        collectableClaims = collectableClaims,
                        collectedClaims = collectedClaims,
                        providerUserInfoList = providerUserInfoList,
                        cancelUrl = pageUriMapper.getCancelUriOrNull(session, authentication.stateOrNull)?.toString(),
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
            "started with proposes a value for. Nothing is saved while the end-user has yet to pass MFA. " +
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
            update = { session, _, user ->
                // The second factor is what proves the end-user may change the claims of the user they signed in
                // as, so nothing is written before it is passed.
                if (mfaManager.isMfaPending(session)) return@fetchOnGoingSessionWithUserThenUpdateAndRedirect session
                val oauth2 = oauth2Manager.fetchOAuth2(session)
                val invitationClaims = interactiveAuthFlowSessionManager.listInvitationClaims(
                    session, oauth2, consentAwareClaimManager.listClaimsCollectedInFlowBySession(session)
                )
                consentAwareCollectedClaimManager.updateInFlow(
                    user = user,
                    client = oauth2Manager.getClient(oauth2),
                    updates = collectedClaimUpdateMapper.toUpdates(
                        values = inputResource.claims,
                        lockedClaims = invitationClaims.lockedClaims,
                        proposedClaims = invitationClaims.proposedClaims
                    ),
                    consentedScopes = oauth2.consentedScopes ?: emptyList()
                )
                session
            },
            mapRedirectUriToResource = { SimpleFlowResource(it.toString()) }
        )
}
