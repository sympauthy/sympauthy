package com.sympauthy.api.flow.resource

import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "A claim the flow asks the end-user for."
)
@Serdeable
data class CollectableClaimResource(
    @get:Schema(
        description = "Identifier of the claim."
    )
    val id: String,
    @get:Schema(
        description = "Whether the end-user must provide a value for this claim before the flow completes."
    )
    val required: Boolean,
    @get:Schema(
        description = "Name of the claim to show the end-user, in the language the request asks for, or its " +
            "identifier when no name is defined for it."
    )
    val name: String,
    @get:Schema(
        description = "Text to show the end-user under the claim, saying what is asked for where its name " +
            "cannot, in the language the request asks for. Absent when no hint is defined for the claim."
    )
    val hint: String?,
    @get:Schema(
        description = "Data type of the claim's value.",
        allowableValues = ["boolean", "date", "email", "number", "phone_number", "string", "timezone"]
    )
    val type: String,
    @get:Schema(
        description = "Group of related claims this claim belongs to. Absent when it belongs to none.",
        allowableValues = ["identity", "address"]
    )
    val group: String?,
    @get:Schema(
        description = "Whether the invitation the flow was started with locks this claim: the end-user is shown " +
            "`value` filled in and cannot change it. Only the sign-up step answers a claim locked."
    )
    val locked: Boolean = false,
    @get:Schema(
        description = "Value the invitation locks this claim to, which the user will hold. Absent unless " +
            "`locked` is true."
    )
    val value: Any? = null
)
