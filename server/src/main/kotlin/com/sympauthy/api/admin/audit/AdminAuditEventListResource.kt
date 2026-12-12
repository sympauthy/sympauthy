package com.sympauthy.api.admin.audit

import com.sympauthy.api.PAGE_PROPERTY_DESCRIPTION
import com.sympauthy.api.SIZE_PROPERTY_DESCRIPTION
import com.sympauthy.api.TOTAL_PROPERTY_DESCRIPTION
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "Paginated list of the security events the record holds.")
@Serdeable
data class AdminAuditEventListResource(
    @get:Schema(description = "The events on this page.")
    val events: List<AdminAuditEventResource>,
    @get:Schema(description = PAGE_PROPERTY_DESCRIPTION)
    val page: Int,
    @get:Schema(description = SIZE_PROPERTY_DESCRIPTION)
    val size: Int,
    @get:Schema(description = TOTAL_PROPERTY_DESCRIPTION)
    val total: Int
)
