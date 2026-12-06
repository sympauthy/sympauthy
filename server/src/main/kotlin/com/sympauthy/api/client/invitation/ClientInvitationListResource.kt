package com.sympauthy.api.client.invitation

import com.sympauthy.api.PAGE_PROPERTY_DESCRIPTION
import com.sympauthy.api.SIZE_PROPERTY_DESCRIPTION
import com.sympauthy.api.TOTAL_PROPERTY_DESCRIPTION
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "Paginated list of invitations this client created.")
@Serdeable
data class ClientInvitationListResource(
    @get:Schema(description = "The invitations on this page.")
    val invitations: List<ClientInvitationResource>,
    @get:Schema(description = PAGE_PROPERTY_DESCRIPTION)
    val page: Int,
    @get:Schema(description = SIZE_PROPERTY_DESCRIPTION)
    val size: Int,
    @get:Schema(description = TOTAL_PROPERTY_DESCRIPTION)
    val total: Int
)
