package com.sympauthy.api.flow.resource

import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "One rule a password the end-user chooses is held to. A length is counted in Unicode code " +
        "points, once the password is in Unicode Normalization Form C (NFC)."
)
@Serdeable
data class PasswordRuleResource(
    @get:Schema(
        description = "Code naming the rule, for the page to word it in the language of the end-user. A code is " +
            "never renamed, and a new one may appear in any release. The codes are:\n\n" +
            "- `min_length`: the fewest characters a password holds.\n" +
            "- `max_length`: the most characters a password holds."
    )
    @get:JsonProperty("code")
    val code: String,
    @get:Schema(
        description = "How `value` is written. `integer` is a whole number.",
        allowableValues = ["integer"]
    )
    @get:JsonProperty("type")
    val type: String,
    @get:Schema(
        description = "The value this server holds the rule to, written as `type` says."
    )
    @get:JsonProperty("value")
    val value: Any
)
