package com.sympauthy.api.admin.audit

import com.sympauthy.api.ADMIN_SURFACE
import com.sympauthy.api.COLLECTION_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.FILTER_PARAMETER_DESCRIPTION
import com.sympauthy.api.FILTER_PARAMETER_NAME
import com.sympauthy.api.PAGE_PARAMETER_DESCRIPTION
import com.sympauthy.api.PaginationUtil
import com.sympauthy.api.SEARCH_PARAMETER_DESCRIPTION
import com.sympauthy.api.SIZE_PARAMETER_DESCRIPTION
import com.sympauthy.api.SORT_PARAMETER_DESCRIPTION
import com.sympauthy.api.TemporarilyUnavailableResponse
import com.sympauthy.api.UNAUTHORIZED_RESPONSE_DESCRIPTION
import com.sympauthy.api.VALUE_INVALID_CHARACTER_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.admin.AdminCollectionCapabilitiesResource
import com.sympauthy.api.admin.AdminCollectionCapabilitiesResourceMapper
import com.sympauthy.api.collectionCriteriaOf
import com.sympauthy.business.collection.AuditEventCollectionManager
import com.sympauthy.business.scope.AdminScopeId
import com.sympauthy.platform.orDefault
import com.sympauthy.security.SecurityRule.ADMIN_AUDIT_READ
import io.micronaut.http.HttpRequest
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.QueryValue
import io.micronaut.security.annotation.Secured
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.Explode
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.enums.ParameterStyle
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import jakarta.inject.Inject

@TemporarilyUnavailableResponse
@Controller("$ADMIN_SURFACE/audit-events")
@Secured(ADMIN_AUDIT_READ)
class AdminAuditEventController(
    @Inject private val auditEventCollectionManager: AuditEventCollectionManager,
    @Inject private val auditEventMapper: AdminAuditEventResourceMapper,
    @Inject private val capabilitiesMapper: AdminCollectionCapabilitiesResourceMapper,
    @Inject private val paginationUtil: PaginationUtil
) {

    @Operation(
        description = "Retrieve the security events this server recorded and still keeps: the sign-ins it " +
                "refused and accepted, the grants it revoked, and the consents, passwords, MFA methods, claims, " +
                "provider links and invitations that changed. A user's events are the ones filtered on `user`. " +
                "Events are ordered by the date they were written, oldest first, unless another order is asked " +
                "for. " +
                "Which fields this collection can be filtered, ordered and searched on is published at " +
                "$ADMIN_SURFACE/audit-events/capabilities.",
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
            ApiResponse(responseCode = "200", description = "Paginated list of security events."),
            ApiResponse(
                responseCode = "400",
                description = COLLECTION_BAD_REQUEST_DESCRIPTION + "\n" +
                    VALUE_INVALID_CHARACTER_BAD_REQUEST_DESCRIPTION
            ),
            ApiResponse(responseCode = "401", description = UNAUTHORIZED_RESPONSE_DESCRIPTION),
            ApiResponse(
                responseCode = "403",
                description = "- `forbidden`: the access token does not carry the scope `admin:audit:read`."
            )
        ]
    )
    @Get
    @SecurityRequirement(name = "admin", scopes = [AdminScopeId.AUDIT_READ])
    suspend fun listAuditEvents(
        request: HttpRequest<*>,
        @QueryValue @Parameter(description = PAGE_PARAMETER_DESCRIPTION) page: Int?,
        @QueryValue @Parameter(description = SIZE_PARAMETER_DESCRIPTION) size: Int?,
        @QueryValue @Parameter(description = SORT_PARAMETER_DESCRIPTION) sort: String?,
        @QueryValue @Parameter(
            description = SEARCH_PARAMETER_DESCRIPTION + " It matches the identifier claims of the user the " +
                    "event is about, as they are now, the identifiers of the clients the event names, the " +
                    "address the event came from and the identifier of the event."
        ) q: String?
    ): AdminAuditEventListResource {
        val pageParams = paginationUtil.resolvePageParams(page, size)
        val criteria = collectionCriteriaOf(request, auditEventCollectionManager.capabilities(), sort, q)
        val events = auditEventCollectionManager.listEvents(criteria, pageParams)
        return AdminAuditEventListResource(
            events = events.items.map(auditEventMapper::toResource),
            page = events.page,
            size = events.size,
            total = events.total
        )
    }

    @Operation(
        description = "Retrieve what the security event collection accepts: the fields it filters on and the " +
                "operators each accepts, the fields it orders on and searches, its own order, and the field " +
                "holding the date of each event with how long this server keeps an event. " +
                "Each `name` is in the language the request asks for, and may be reworded in any release.",
        tags = ["admin"],
        responses = [
            ApiResponse(responseCode = "200", description = "What the security event collection accepts."),
            ApiResponse(responseCode = "401", description = UNAUTHORIZED_RESPONSE_DESCRIPTION),
            ApiResponse(
                responseCode = "403",
                description = "- `forbidden`: the access token does not carry the scope `admin:audit:read`."
            )
        ]
    )
    @Get("/capabilities")
    @SecurityRequirement(name = "admin", scopes = [AdminScopeId.AUDIT_READ])
    suspend fun getAuditEventCapabilities(request: HttpRequest<*>): AdminCollectionCapabilitiesResource =
        capabilitiesMapper.toResource(auditEventCollectionManager.capabilities(), request.locale.orDefault())
}
