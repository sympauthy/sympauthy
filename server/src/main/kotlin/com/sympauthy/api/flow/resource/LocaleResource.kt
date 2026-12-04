package com.sympauthy.api.flow.resource

import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "A language the end-user can pick."
)
@Serdeable
class LocaleResource(
    @get:Schema(
        description = "BCP 47 language tag of the language, in its canonical form.",
        example = "fr"
    )
    val id: String,
    @get:Schema(
        description = "Name of the language in the language itself, with its region where the tag names one. " +
            "A language whose own name this server does not know is named in English.",
        example = "français"
    )
    val name: String
)
