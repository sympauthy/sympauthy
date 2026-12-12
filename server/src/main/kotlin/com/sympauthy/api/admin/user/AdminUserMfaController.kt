package com.sympauthy.api.admin.user

import com.sympauthy.api.ADMIN_SURFACE
import com.sympauthy.api.BODY_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.BODY_TOO_LARGE_RESPONSE_DESCRIPTION
import com.sympauthy.api.COLLECTION_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.COLLECTION_SEARCH_UNSUPPORTED_DESCRIPTION
import com.sympauthy.api.FILTER_PARAMETER_DESCRIPTION
import com.sympauthy.api.FILTER_PARAMETER_NAME
import com.sympauthy.api.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.api.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.PAGE_PARAMETER_DESCRIPTION
import com.sympauthy.api.PARAMETER_MALFORMED_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.PaginationUtil
import com.sympauthy.api.RETURN_URI_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.RETURN_URL_DESCRIPTION
import com.sympauthy.api.SIZE_PARAMETER_DESCRIPTION
import com.sympauthy.api.SORT_PARAMETER_DESCRIPTION
import com.sympauthy.api.TemporarilyUnavailableResponse
import com.sympauthy.api.UNAUTHORIZED_RESPONSE_DESCRIPTION
import com.sympauthy.api.admin.AdminCollectionCapabilitiesResource
import com.sympauthy.api.admin.AdminCollectionCapabilitiesResourceMapper
import com.sympauthy.api.collectionCriteriaOf
import com.sympauthy.api.exception.httpExceptionOf
import com.sympauthy.api.orNotFound
import com.sympauthy.business.audit.AuditCause
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.client.ClientRedirectUriManager
import com.sympauthy.business.collection.MfaEnrollmentCollectionManager
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.AuthorizationFlowManager
import com.sympauthy.business.flow.InteractiveFlowEngine
import com.sympauthy.business.flow.type.mfaenrollment.MfaEnrollmentInteractiveFlowTypeManager
import com.sympauthy.business.mfa.PasskeyManager
import com.sympauthy.business.mfa.TotpManager
import com.sympauthy.business.scope.AdminScopeId
import com.sympauthy.business.securitycontext.ObservedRequest
import com.sympauthy.business.user.UserManager
import com.sympauthy.config.mfa.EnabledMfaConfig
import com.sympauthy.config.mfa.MfaConfig
import com.sympauthy.platform.orDefault
import com.sympauthy.platform.telemetry.ObservedRequestFilter.Companion.OBSERVED_REQUEST
import com.sympauthy.security.SecurityRule.ADMIN_USERS_READ
import com.sympauthy.security.SecurityRule.ADMIN_USERS_WRITE
import com.sympauthy.security.userId
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.micronaut.http.HttpStatus.NOT_FOUND
import io.micronaut.http.annotation.*
import io.micronaut.security.annotation.Secured
import io.micronaut.security.authentication.Authentication
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.Explode
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.enums.ParameterStyle
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import jakarta.inject.Inject
import java.util.*

@TemporarilyUnavailableResponse
@Controller("$ADMIN_SURFACE/users/{userId}/mfa")
class AdminUserMfaController(
    @Inject private val userManager: UserManager,
    @Inject private val totpManager: TotpManager,
    @Inject private val passkeyManager: PasskeyManager,
    @Inject private val mfaEnrollmentCollectionManager: MfaEnrollmentCollectionManager,
    @Inject private val mfaMapper: AdminUserMfaMethodResourceMapper,
    @Inject private val capabilitiesMapper: AdminCollectionCapabilitiesResourceMapper,
    @Inject private val authorizationFlowManager: AuthorizationFlowManager,
    @Inject private val clientRedirectUriManager: ClientRedirectUriManager,
    @Inject private val clientManager: ClientManager,
    @Inject private val mfaEnrollmentManager: MfaEnrollmentInteractiveFlowTypeManager,
    @Inject private val engine: InteractiveFlowEngine,
    @Inject private val pageUriMapper: InteractiveFlowStepPageUriMapper,
    @Inject private val interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil,
    @Inject private val uncheckedMfaConfig: MfaConfig,
    @Inject private val paginationUtil: PaginationUtil,
) {

    @Operation(
        description = "Retrieve the MFA methods enrolled for a user: their TOTP MFA methods and their passkeys, " +
                "whether or not the configuration enables each. A method the end-user has not confirmed yet is " +
                "not listed. " +
                "MFA methods are ordered by the date they were confirmed, oldest first, unless another " +
                "order is asked for. " +
                "Which fields this collection can be filtered and ordered on is published at " +
                "$ADMIN_SURFACE/users/{userId}/mfa/capabilities.",
        tags = ["admin"],
        parameters = [
            Parameter(
                name = FILTER_PARAMETER_NAME,
                `in` = ParameterIn.QUERY,
                description = FILTER_PARAMETER_DESCRIPTION,
                style = ParameterStyle.FORM,
                explode = Explode.TRUE,
                schema = Schema(
                    type = "object",
                    additionalProperties = Schema.AdditionalPropertiesValue.USE_ADDITIONAL_PROPERTIES_ANNOTATION,
                    additionalPropertiesSchema = String::class
                )
            )
        ],
        responses = [
            ApiResponse(responseCode = "200", description = "Paginated list of MFA methods."),
            ApiResponse(
                responseCode = "400",
                description = COLLECTION_BAD_REQUEST_DESCRIPTION + COLLECTION_SEARCH_UNSUPPORTED_DESCRIPTION
            ),
            ApiResponse(responseCode = "401", description = UNAUTHORIZED_RESPONSE_DESCRIPTION),
            ApiResponse(
                responseCode = "403",
                description = "- `forbidden`: the access token does not carry the scope `admin:users:read`."
            ),
            ApiResponse(
                responseCode = "404",
                description = "- `not_found`: no user has this identifier."
            )
        ]
    )
    @Get
    @Secured(ADMIN_USERS_READ)
    @SecurityRequirement(name = "admin", scopes = [AdminScopeId.USERS_READ])
    suspend fun listMfaMethods(
        request: HttpRequest<*>,
        @PathVariable @Parameter(description = "Identifier of the user.") userId: UUID,
        @QueryValue @Parameter(description = PAGE_PARAMETER_DESCRIPTION) page: Int?,
        @QueryValue @Parameter(description = SIZE_PARAMETER_DESCRIPTION) size: Int?,
        @QueryValue @Parameter(description = SORT_PARAMETER_DESCRIPTION) sort: String?
    ): AdminUserMfaMethodListResource {
        val pageParams = paginationUtil.resolvePageParams(page, size)
        val criteria = collectionCriteriaOf(request, mfaEnrollmentCollectionManager.capabilities(), sort)
        val user = userManager.findByIdOrNull(userId).orNotFound()
        val enrollments = mfaEnrollmentCollectionManager.listConfirmedEnrollments(user, criteria, pageParams)
        return AdminUserMfaMethodListResource(
            mfaMethods = enrollments.items.map(mfaMapper::toResource),
            page = enrollments.page,
            size = enrollments.size,
            total = enrollments.total
        )
    }

    @Operation(
        description = "Retrieve what the collection of a user's MFA methods accepts: the fields it filters " +
                "on and the operators each accepts, the fields it orders on, and its own order. It searches " +
                "nothing. " +
                "Each `name` is in the language the request asks for, and may be reworded in any release.",
        tags = ["admin"],
        responses = [
            ApiResponse(responseCode = "200", description = "What the collection of a user's MFA methods accepts."),
            ApiResponse(responseCode = "400", description = PARAMETER_MALFORMED_BAD_REQUEST_DESCRIPTION),
            ApiResponse(responseCode = "401", description = UNAUTHORIZED_RESPONSE_DESCRIPTION),
            ApiResponse(
                responseCode = "403",
                description = "- `forbidden`: the access token does not carry the scope `admin:users:read`."
            )
        ]
    )
    @Get("/capabilities")
    @Secured(ADMIN_USERS_READ)
    @SecurityRequirement(name = "admin", scopes = [AdminScopeId.USERS_READ])
    suspend fun getMfaCapabilities(
        request: HttpRequest<*>,
        @PathVariable @Parameter(
            description = "Identifier of a user. It is not looked up: the answer is the same for every user."
        ) userId: UUID
    ): AdminCollectionCapabilitiesResource =
        capabilitiesMapper.toResource(mfaEnrollmentCollectionManager.capabilities(), request.locale.orDefault())

    @Operation(
        description = "Revoke an MFA method of a user. Where the configuration requires MFA, an end-user " +
                "left with no MFA method enrolls a new one the next time they sign in. Revoking a passkey also " +
                "revokes every grant the end-user signed in to with it, with `revoked_by` `passkey_removed`.",
        tags = ["admin"],
        responses = [
            ApiResponse(responseCode = "204", description = "The MFA method was revoked."),
            ApiResponse(responseCode = "400", description = PARAMETER_MALFORMED_BAD_REQUEST_DESCRIPTION),
            ApiResponse(responseCode = "401", description = UNAUTHORIZED_RESPONSE_DESCRIPTION),
            ApiResponse(
                responseCode = "403",
                description = "- `forbidden`: the access token does not carry the scope `admin:users:write`."
            ),
            ApiResponse(
                responseCode = "404",
                description = "- `not_found`: no user has the identifier `userId`, or the user has no confirmed " +
                        "MFA method with the identifier `mfaId`."
            )
        ]
    )
    @Delete("/{mfaId}")
    @Secured(ADMIN_USERS_WRITE)
    @SecurityRequirement(name = "admin", scopes = [AdminScopeId.USERS_WRITE])
    @Status(HttpStatus.NO_CONTENT)
    suspend fun revokeMfaMethod(
        @PathVariable @Parameter(description = "Identifier of the user.") userId: UUID,
        @PathVariable @Parameter(description = "Identifier of the MFA method to revoke.") mfaId: UUID,
        authentication: Authentication
    ) {
        userManager.findByIdOrNull(userId).orNotFound()
        val enrollment = totpManager.findConfirmedEnrollmentOrNull(mfaId)
        if (enrollment != null) {
            if (enrollment.userId != userId) {
                throw httpExceptionOf(NOT_FOUND, "not_found", "description.not_found")
            }
            totpManager.deleteEnrollment(enrollment, AuditCause.Administrator(authentication.userId))
            return
        }
        val passkey = passkeyManager.findByIdOrNull(mfaId)?.takeIf { it.userId == userId }.orNotFound()
        passkeyManager.deletePasskey(passkey, AuditCause.Administrator(authentication.userId))
    }

    @Operation(
        description = "Start enrolling an MFA method for a user. Send the end-user's browser to " +
                "`redirect_url`: the end-user confirms a request made by an administrator, enrolls the MFA " +
                "method, and is sent back to `return_uri`. The MFA method offered is TOTP alone, never a passkey. " +
                RETURN_URL_DESCRIPTION,
        tags = ["admin"],
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "Where to send the end-user's browser to enroll an MFA method.",
                useReturnTypeSchema = true
            ),
            ApiResponse(
                responseCode = "400",
                description = "- `admin.users.mfa.enrollment.mfa_disabled`: `mfa.totp.enabled` is not `true` in " +
                        "the configuration.\n" + RETURN_URI_BAD_REQUEST_DESCRIPTION + "\n" +
                        PARAMETER_MALFORMED_BAD_REQUEST_DESCRIPTION + "\n" +
                        BODY_BAD_REQUEST_DESCRIPTION
            ),
            ApiResponse(responseCode = "401", description = UNAUTHORIZED_RESPONSE_DESCRIPTION),
            ApiResponse(
                responseCode = "403",
                description = "- `forbidden`: the access token does not carry the scope `admin:users:write`."
            ),
            ApiResponse(
                responseCode = "404",
                description = "- `not_found`: no user has the identifier `userId`, or `client_id` is absent or " +
                        "names no client."
            ),
            ApiResponse(responseCode = "413", description = BODY_TOO_LARGE_RESPONSE_DESCRIPTION)
        ]
    )
    @Post("/enrollment")
    @Secured(ADMIN_USERS_WRITE)
    @SecurityRequirement(name = "admin", scopes = [AdminScopeId.USERS_WRITE])
    suspend fun startEnrollment(
        @PathVariable @Parameter(description = "Identifier of the user.") userId: UUID,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest,
        @Body resource: AdminUserMfaEnrollmentInputResource
    ): AdminUserMfaEnrollmentResource {
        // Fail fast (before creating any session) when TOTP, the one method such an enrollment offers, is not enabled.
        if ((uncheckedMfaConfig as? EnabledMfaConfig)?.totp != true) {
            throw recoverableBusinessExceptionOf(
                "admin.users.mfa.enrollment.mfa_disabled",
                "description.admin.users.mfa.enrollment.mfa_disabled"
            )
        }

        // Both the target user and the named client must exist.
        val user = userManager.findByIdOrNull(userId).orNotFound()
        val client = resource.clientId
            ?.let { clientManager.findClientByIdOrNull(it) }
            .orNotFound()

        // Checked against the return URIs the client declared, so the browser is never sent anywhere else.
        val returnUri = clientRedirectUriManager.parseRequestedReturnUri(client, resource.returnUri)

        // Admin-initiated: pass a null client id so the confirmation shows "an administrator".
        val flow = authorizationFlowManager.getDefaultInteractiveFlow()
        val session = mfaEnrollmentManager.startMfaEnrollmentSession(
            user = user,
            returnUri = returnUri,
            returnState = clientRedirectUriManager.parseRequestedReturnState(resource.returnState),
            flow = flow,
            initiatingClientId = null
        )
        interactiveAuthFlowSessionControllerUtil.observeStartedSession(session, observedRequest)

        // The resulting redirect URI already carries the signed state as a query parameter.
        val (steppedSession, page) = engine.advance(session)
        val redirectUri = pageUriMapper.toRedirectUri(steppedSession, flow, page)
        return AdminUserMfaEnrollmentResource(
            redirectUrl = redirectUri.toString()
        )
    }
}
