package com.sympauthy.api.operator.admin

import com.sympauthy.api.ADMIN_SURFACE
import com.sympauthy.api.exception.recoverableHttpExceptionOf
import com.sympauthy.api.operator.admin.mapper.AdminCollectionCapabilitiesResourceMapper
import com.sympauthy.api.operator.admin.mapper.AdminInvitationResourceMapper
import com.sympauthy.api.operator.admin.resource.AdminCollectionCapabilitiesResource
import com.sympauthy.api.operator.admin.resource.AdminCreateInvitationInputResource
import com.sympauthy.api.operator.admin.resource.AdminCreatedInvitationResource
import com.sympauthy.api.operator.admin.resource.AdminInvitationDetailResource
import com.sympauthy.api.operator.admin.resource.AdminInvitationListResource
import com.sympauthy.api.util.BODY_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.util.BODY_TOO_LARGE_RESPONSE_DESCRIPTION
import com.sympauthy.api.util.CLAIM_VALUE_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.util.COLLECTION_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.util.FILTER_PARAMETER_DESCRIPTION
import com.sympauthy.api.util.FILTER_PARAMETER_NAME
import com.sympauthy.api.util.INVITATION_EXPIRES_AT_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.util.PAGE_PARAMETER_DESCRIPTION
import com.sympauthy.api.util.PARAMETER_MALFORMED_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.util.PaginationUtil
import com.sympauthy.api.util.RETRY_AFTER_HEADER_DESCRIPTION
import com.sympauthy.api.util.SEARCH_PARAMETER_DESCRIPTION
import com.sympauthy.api.util.SIZE_PARAMETER_DESCRIPTION
import com.sympauthy.api.util.SORT_PARAMETER_DESCRIPTION
import com.sympauthy.api.util.TEMPORARILY_UNAVAILABLE_RESPONSE_DESCRIPTION
import com.sympauthy.api.util.UNAUTHORIZED_RESPONSE_DESCRIPTION
import com.sympauthy.api.util.collectionCriteriaOf
import com.sympauthy.api.util.orNotFound
import com.sympauthy.api.util.parseInvitationExpiresAt
import com.sympauthy.business.audience.manager.AudienceManager
import com.sympauthy.business.collection.manager.InvitationCollectionManager
import com.sympauthy.business.invitation.manager.InvitationManager
import com.sympauthy.business.invitation.model.InvitationActor
import com.sympauthy.business.scope.model.AdminScopeId
import com.sympauthy.platform.util.orDefault
import com.sympauthy.security.SecurityRule.ADMIN_INVITATIONS_READ
import com.sympauthy.security.SecurityRule.ADMIN_INVITATIONS_WRITE
import com.sympauthy.security.userId
import io.micronaut.http.HttpHeaders.RETRY_AFTER
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.micronaut.http.annotation.*
import io.micronaut.security.annotation.Secured
import io.micronaut.security.authentication.Authentication
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.Explode
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.enums.ParameterStyle
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import jakarta.inject.Inject
import java.util.*

@ApiResponse(
    responseCode = "503",
    description = TEMPORARILY_UNAVAILABLE_RESPONSE_DESCRIPTION,
    headers = [
        Header(name = RETRY_AFTER, description = RETRY_AFTER_HEADER_DESCRIPTION, schema = Schema(type = "integer"))
    ]
)
@Controller("$ADMIN_SURFACE/invitations")
class AdminInvitationController(
    @Inject private val audienceManager: AudienceManager,
    @Inject private val invitationManager: InvitationManager,
    @Inject private val invitationCollectionManager: InvitationCollectionManager,
    @Inject private val invitationMapper: AdminInvitationResourceMapper,
    @Inject private val capabilitiesMapper: AdminCollectionCapabilitiesResourceMapper,
    @Inject private val paginationUtil: PaginationUtil
) {

    @Operation(
        description = "Create an invitation to an audience. This response is the only one carrying the " +
                "invitation's token.",
        tags = ["admin"],
        responses = [
            ApiResponse(responseCode = "201", description = "The invitation, with its token."),
            ApiResponse(
                responseCode = "400",
                description = INVITATION_EXPIRES_AT_BAD_REQUEST_DESCRIPTION + "\n" +
                        "- `invitation.unknown_audience`: `audience_id` names an audience that is not " +
                        "configured.\n" +
                        "- `invitation.unknown_claim`: `claims` names a claim that is not configured or " +
                        "not enabled.\n" +
                        "- `invitation.claim_of_another_audience`: `claims` names a claim restricted to another " +
                        "audience.\n" +
                        "- `invitation.locked_claim_not_assigned`: `locked_claims` names a claim absent from " +
                        "`claims`, or present there with a blank value.\n" +
                        CLAIM_VALUE_BAD_REQUEST_DESCRIPTION + "\n" +
                        BODY_BAD_REQUEST_DESCRIPTION
            ),
            ApiResponse(responseCode = "401", description = UNAUTHORIZED_RESPONSE_DESCRIPTION),
            ApiResponse(
                responseCode = "403",
                description = "- `forbidden`: the access token does not carry the scope `admin:invitations:write`."
            ),
            ApiResponse(responseCode = "413", description = BODY_TOO_LARGE_RESPONSE_DESCRIPTION)
        ]
    )
    @Post
    @Status(HttpStatus.CREATED)
    @Secured(ADMIN_INVITATIONS_WRITE)
    @SecurityRequirement(name = "admin", scopes = [AdminScopeId.INVITATIONS_WRITE])
    suspend fun createInvitation(
        @Body input: AdminCreateInvitationInputResource,
        authentication: Authentication
    ): AdminCreatedInvitationResource {
        val expiresAt = parseInvitationExpiresAt(input.expiresAt)
        val audience = audienceManager.findAudienceByIdOrNull(input.audienceId) ?: throw recoverableHttpExceptionOf(
            HttpStatus.BAD_REQUEST, "invitation.unknown_audience", "description.invitation.unknown_audience",
            "audience" to input.audienceId
        )
        val (invitation, rawToken) = invitationManager.createInvitation(
            audience = audience,
            claims = input.claims,
            lockedClaims = input.lockedClaims,
            note = input.note,
            expiresAt = expiresAt,
            createdBy = InvitationActor.Admin(authentication.userId),
        )
        return invitationMapper.toCreatedResource(invitation, rawToken)
    }

    @Operation(
        description = "Retrieve the invitations, whoever created them. " +
                "Invitations are ordered by creation date, oldest first, unless another order is asked for. " +
                "Which fields this collection can be filtered, ordered and searched on is published at " +
                "$ADMIN_SURFACE/invitations/capabilities.",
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
            ApiResponse(responseCode = "200", description = "Paginated list of invitations."),
            ApiResponse(responseCode = "400", description = COLLECTION_BAD_REQUEST_DESCRIPTION),
            ApiResponse(responseCode = "401", description = UNAUTHORIZED_RESPONSE_DESCRIPTION),
            ApiResponse(
                responseCode = "403",
                description = "- `forbidden`: the access token does not carry the scope `admin:invitations:read`."
            )
        ]
    )
    @Get
    @Secured(ADMIN_INVITATIONS_READ)
    @SecurityRequirement(name = "admin", scopes = [AdminScopeId.INVITATIONS_READ])
    suspend fun listInvitations(
        request: HttpRequest<*>,
        @QueryValue @Parameter(description = PAGE_PARAMETER_DESCRIPTION) page: Int?,
        @QueryValue @Parameter(description = SIZE_PARAMETER_DESCRIPTION) size: Int?,
        @QueryValue @Parameter(description = SORT_PARAMETER_DESCRIPTION) sort: String?,
        @QueryValue @Parameter(
            description = SEARCH_PARAMETER_DESCRIPTION + " It matches the token prefix and the note of the " +
                    "invitation."
        ) q: String?
    ): AdminInvitationListResource {
        val pageParams = paginationUtil.resolvePageParams(page, size)
        val criteria = collectionCriteriaOf(request, invitationCollectionManager.capabilities(), sort, q)
        val invitations = invitationCollectionManager.listInvitations(criteria, pageParams)
        return AdminInvitationListResource(
            invitations = invitations.items.map(invitationMapper::toSummaryResource),
            page = invitations.page,
            size = invitations.size,
            total = invitations.total
        )
    }

    @Operation(
        description = "Retrieve what the invitation collection accepts: the fields it filters on and the " +
                "operators each accepts, the fields it orders on and searches, and its own order. " +
                "Each `name` is in the language the request asks for, and may be reworded in any release.",
        tags = ["admin"],
        responses = [
            ApiResponse(responseCode = "200", description = "What the invitation collection accepts."),
            ApiResponse(responseCode = "401", description = UNAUTHORIZED_RESPONSE_DESCRIPTION),
            ApiResponse(
                responseCode = "403",
                description = "- `forbidden`: the access token does not carry the scope `admin:invitations:read`."
            )
        ]
    )
    @Get("/capabilities")
    @Secured(ADMIN_INVITATIONS_READ)
    @SecurityRequirement(name = "admin", scopes = [AdminScopeId.INVITATIONS_READ])
    suspend fun getInvitationCapabilities(request: HttpRequest<*>): AdminCollectionCapabilitiesResource =
        capabilitiesMapper.toResource(invitationCollectionManager.capabilities(), request.locale.orDefault())

    @Operation(
        description = "Retrieve an invitation, with who created it, consumed it and revoked it.",
        tags = ["admin"],
        responses = [
            ApiResponse(responseCode = "200", description = "The invitation."),
            ApiResponse(responseCode = "400", description = PARAMETER_MALFORMED_BAD_REQUEST_DESCRIPTION),
            ApiResponse(responseCode = "401", description = UNAUTHORIZED_RESPONSE_DESCRIPTION),
            ApiResponse(
                responseCode = "403",
                description = "- `forbidden`: the access token does not carry the scope `admin:invitations:read`."
            ),
            ApiResponse(
                responseCode = "404",
                description = "- `not_found`: no invitation has this identifier."
            )
        ]
    )
    @Get("/{invitationId}")
    @Secured(ADMIN_INVITATIONS_READ)
    @SecurityRequirement(name = "admin", scopes = [AdminScopeId.INVITATIONS_READ])
    suspend fun getInvitation(
        @PathVariable @Parameter(description = "Identifier of the invitation.") invitationId: UUID
    ): AdminInvitationDetailResource {
        val invitation = invitationCollectionManager.findInvitationOrNull(invitationId).orNotFound()
        return invitationMapper.toDetailResource(invitation)
    }

    @Operation(
        description = "Revoke a pending invitation. Its token can no longer be used, and it is recorded as " +
                "revoked by the user the access token was issued for.",
        tags = ["admin"],
        responses = [
            ApiResponse(responseCode = "200", description = "The invitation, now `revoked`."),
            ApiResponse(
                responseCode = "400",
                description = "- `invitation.cannot_revoke`: the invitation is not `pending`.\n" +
                        PARAMETER_MALFORMED_BAD_REQUEST_DESCRIPTION
            ),
            ApiResponse(responseCode = "401", description = UNAUTHORIZED_RESPONSE_DESCRIPTION),
            ApiResponse(
                responseCode = "403",
                description = "- `forbidden`: the access token does not carry the scope `admin:invitations:write`."
            ),
            ApiResponse(
                responseCode = "404",
                description = "- `not_found`: no invitation has this identifier."
            )
        ]
    )
    @Post("/{invitationId}/revoke")
    @Secured(ADMIN_INVITATIONS_WRITE)
    @SecurityRequirement(name = "admin", scopes = [AdminScopeId.INVITATIONS_WRITE])
    suspend fun revokeInvitation(
        @PathVariable @Parameter(description = "Identifier of the invitation to revoke.") invitationId: UUID,
        authentication: Authentication
    ): AdminInvitationDetailResource {
        val invitation = invitationManager.findByIdOrNull(invitationId).orNotFound()
        val revoked = invitationCollectionManager.revokeInvitation(
            invitation, InvitationActor.Admin(authentication.userId)
        )
        return invitationMapper.toDetailResource(revoked)
    }
}
