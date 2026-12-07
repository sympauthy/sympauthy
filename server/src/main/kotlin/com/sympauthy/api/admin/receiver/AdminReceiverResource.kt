package com.sympauthy.api.admin.receiver

import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "A server the configuration declares as receiving callbacks about the clients referencing it, " +
            "without its credentials."
)
@Serdeable
data class AdminReceiverResource(
    @get:Schema(description = "Identifier of the receiver.")
    @get:JsonProperty("id")
    val id: String,
    @get:Schema(description = "URL this server sends the `authorization` callback to.")
    @get:JsonProperty("url")
    val url: String,
    @get:ArraySchema(
        arraySchema = Schema(
            description = "Callbacks the receiver receives, for every client referencing it."
        ),
        schema = Schema(allowableValues = ["authorization"])
    )
    @get:JsonProperty("callbacks")
    val callbacks: List<String>
)
