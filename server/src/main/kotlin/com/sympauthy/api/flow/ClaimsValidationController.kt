package com.sympauthy.api.flow

import com.sympauthy.api.FLOW_SURFACE
import com.sympauthy.api.exception.recoverableHttpExceptionOf
import com.sympauthy.api.filter.ObservedRequestFilter.Companion.OBSERVED_REQUEST
import com.sympauthy.api.flow.mapper.ClaimsValidationFlowResultResourceMapper
import com.sympauthy.api.flow.resource.ClaimValidationInputResource
import com.sympauthy.api.flow.resource.ClaimsValidationFlowResource
import com.sympauthy.api.flow.resource.ResendClaimsValidationCodeResultResource
import com.sympauthy.api.flow.resource.ResendClaimsValidationInputResource
import com.sympauthy.api.flow.resource.SimpleFlowResource
import com.sympauthy.api.flow.util.FLOW_FAILURE_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_HEADER_STATE_UNAUTHORIZED_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_QUERY_STATE_UNAUTHORIZED_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_REDIRECT_RESPONSE_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_SIGNED_IN_SESSION_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.flow.util.FLOW_STATE_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.mapper.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.util.BODY_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.util.BODY_TOO_LARGE_RESPONSE_DESCRIPTION
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.business.flow.auth.manager.InteractiveAuthFlowSessionClaimValidationManager
import com.sympauthy.business.flow.mfa.manager.InteractiveFlowSessionMfaManager
import com.sympauthy.business.securitycontext.model.ObservedRequest
import com.sympauthy.business.validationcode.manager.ValidationCodeManager
import com.sympauthy.business.validationcode.model.ValidationCodeMedia
import com.sympauthy.platform.util.enumValueOfWireNameOrNull
import com.sympauthy.platform.util.wireName
import com.sympauthy.security.SecurityRule.HAS_STATE
import com.sympauthy.security.stateOrNull
import io.micronaut.http.HttpStatus.BAD_REQUEST
import io.micronaut.http.annotation.Body
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.Post
import io.micronaut.http.annotation.RequestAttribute
import io.micronaut.security.annotation.Secured
import io.micronaut.security.authentication.Authentication
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import jakarta.inject.Inject

@Secured(HAS_STATE)
@Controller("$FLOW_SURFACE/claims/validation")
class ClaimsValidationController(
    @Inject private val claimValidationManager: InteractiveAuthFlowSessionClaimValidationManager,
    @Inject private val mfaManager: InteractiveFlowSessionMfaManager,
    @Inject private val validationCodeManager: ValidationCodeManager,
    @Inject private val interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil,
    @Inject private val resourceMapper: ClaimsValidationFlowResultResourceMapper,
    @Inject private val pageUriMapper: InteractiveFlowStepPageUriMapper
) {

    @Operation(
        description = "Retrieve the claims validation step for one media: the validation code the end-user is " +
            "to enter, sent first if none was sent to the value the claim holds yet. A code already sent is not " +
            "sent again; `POST /api/v1/flow/claims/validation/resend` sends a new one. A value written since " +
            "the last code is sent one at once if that code has reached its `resend_date` or expired, and " +
            "otherwise answered with that code, for the resend to send one to the new value. When no claim " +
            "is left to validate through `media`, and while the end-user has yet to pass MFA, the response " +
            "carries only `redirect_url`. " + FLOW_FAILURE_DESCRIPTION,
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The validation code expected, or the `redirect_url` to send the browser to instead.",
                useReturnTypeSchema = true
            ),
            ApiResponse(
                responseCode = "400",
                description = FLOW_STATE_BAD_REQUEST_DESCRIPTION + "\n" + UNKNOWN_MEDIA_BAD_REQUEST_DESCRIPTION
            ),
            ApiResponse(responseCode = "401", description = FLOW_QUERY_STATE_UNAUTHORIZED_DESCRIPTION)
        ],
        tags = ["flow"]
    )
    @Get("/{media}")
    suspend fun getValidationCodeToCollectForMedia(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest,
        @Parameter(
            description = "Media to validate claims through.",
            schema = Schema(type = "string", allowableValues = ["email", "sms"])
        ) media: String,
    ): ClaimsValidationFlowResource {
        val validationCodeMedia = toMedia(media)
        return interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionWithUserThenRunAndRedirect(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            run = { session, _, user ->
                // A code is sent to a value the user holds, so none is before the second factor that user calls for
                // is passed.
                if (mfaManager.isMfaPending(session)) return@fetchOnGoingSessionWithUserThenRunAndRedirect null
                claimValidationManager.getOrSendValidationCode(
                    session = session,
                    user = user,
                    media = validationCodeMedia,
                )?.let {
                    resourceMapper.toFlowResource(
                        validationCode = it,
                        codeLength = validationCodeManager.validationCodeLength,
                        cancelUrl = pageUriMapper.getCancelUriOrNull(session, authentication.stateOrNull)?.toString()
                    )
                }
            },
            mapResultToResource = { it },
            mapRedirectUriToResource = {
                resourceMapper.toFlowResource(
                    media = validationCodeMedia,
                    redirectUri = it
                )
            }
        )
    }

    @Operation(
        description = "Validate the claims a validation code was sent for, with the code the end-user entered. " +
            "Nothing is validated, and the code is not checked, while the end-user has yet to pass MFA. " +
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
                    "\n- `flow.claim_validation.invalid_code`: `code` matches no validation code sent through " +
                    "`media` during this interactive flow session, or matches one sent to a value the claim no " +
                    "longer holds.\n" +
                    "- `flow.claim_validation.expired_code`: `code` matches a validation code that has expired.\n" +
                    UNKNOWN_MEDIA_BAD_REQUEST_DESCRIPTION + "\n" +
                    BODY_BAD_REQUEST_DESCRIPTION
            ),
            ApiResponse(responseCode = "401", description = FLOW_HEADER_STATE_UNAUTHORIZED_DESCRIPTION),
            ApiResponse(responseCode = "413", description = BODY_TOO_LARGE_RESPONSE_DESCRIPTION)
        ],
        tags = ["flow"]
    )
    @Post
    suspend fun validate(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest,
        @Body inputResource: ClaimValidationInputResource
    ): SimpleFlowResource =
        interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionWithUserThenUpdateAndRedirect(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            update = { session, _, user ->
                if (mfaManager.isMfaPending(session)) return@fetchOnGoingSessionWithUserThenUpdateAndRedirect session
                claimValidationManager.validateClaimsByCode(
                    session = session,
                    user = user,
                    media = toMedia(inputResource.media),
                    code = inputResource.code
                )
                session
            },
            mapRedirectUriToResource = { redirectUri -> SimpleFlowResource(redirectUri.toString()) }
        )

    @Operation(
        description = "Send a new validation code through a media, to the value the claim holds now. A code " +
            "sent through it earlier in this interactive flow session is still accepted until it expires, " +
            "while the claim holds the value it was sent to. Nothing is sent, and `resent` is " +
            "`false`, when no code was sent through it yet, when the earlier code has neither expired nor " +
            "reached its `resend_date`, when no claim is left to validate through it, or while the end-user has " +
            "yet to pass MFA.",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "Whether a new validation code was sent, and that code when it was.",
                useReturnTypeSchema = true
            ),
            ApiResponse(
                responseCode = "400",
                description = FLOW_STATE_BAD_REQUEST_DESCRIPTION + FLOW_SIGNED_IN_SESSION_BAD_REQUEST_DESCRIPTION +
                    "\n" + UNKNOWN_MEDIA_BAD_REQUEST_DESCRIPTION + "\n" +
                    BODY_BAD_REQUEST_DESCRIPTION
            ),
            ApiResponse(responseCode = "401", description = FLOW_HEADER_STATE_UNAUTHORIZED_DESCRIPTION),
            ApiResponse(responseCode = "413", description = BODY_TOO_LARGE_RESPONSE_DESCRIPTION)
        ],
        tags = ["flow"]
    )
    @Post("/resend")
    suspend fun resendValidationCodes(
        authentication: Authentication,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest,
        @Body inputResource: ResendClaimsValidationInputResource
    ): ResendClaimsValidationCodeResultResource =
        interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionWithUserThenRun(
            state = authentication.stateOrNull,
            observedRequest = observedRequest,
            run = { session, _, user ->
                val media = toMedia(inputResource.media)
                if (mfaManager.isMfaPending(session)) {
                    return@fetchOnGoingSessionWithUserThenRun resourceMapper.toResendResultResource(
                        media = media,
                        resent = false,
                        newValidationCode = null,
                    )
                }

                val result = claimValidationManager.resendValidationCode(
                    session = session,
                    user = user,
                    media = media
                )
                val resent = result.resent

                resourceMapper.toResendResultResource(
                    media = media,
                    resent = resent,
                    newValidationCode = if (resent) result.validationCode else null,
                )
            }
        )

    /**
     * The media [media] names, in the spelling the flow resources publish it in.
     *
     * A value naming none throws the recoverable `flow.claim_validation.unknown_media`: the caller can send
     * another. The failure is an `api` one, so `handleException` never sees it and the interactive flow
     * session survives it.
     */
    private fun toMedia(media: String): ValidationCodeMedia =
        enumValueOfWireNameOrNull<ValidationCodeMedia>(media) ?: throw recoverableHttpExceptionOf(
            BAD_REQUEST, "flow.claim_validation.unknown_media", "description.flow.claim_validation.unknown_media",
            "media" to media,
            "supportedValues" to ValidationCodeMedia.entries.joinToString(", ") { it.wireName }
        )

    private companion object {
        const val UNKNOWN_MEDIA_BAD_REQUEST_DESCRIPTION =
            "- `flow.claim_validation.unknown_media`: `media` names no media a validation code is sent through."
    }
}
