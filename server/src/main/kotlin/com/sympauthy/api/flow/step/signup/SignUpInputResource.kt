package com.sympauthy.api.flow.step.signup

import com.fasterxml.jackson.annotation.JsonAnySetter
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "Password of the user to create and, beside it, its identifier claim values keyed by claim " +
        "identifier. A key naming no claim is ignored."
)
@Serdeable
class SignUpInputResource(
    @get:Schema(
        description = "Password of the user to create, held to the `password_rules` the sign-up step publishes. " +
            "It is stored in Unicode Normalization Form C (NFC), so two spellings of one text are one password. " +
            "When absent, the request is refused with `flow.password.sign_up.missing_password`."
    )
    val password: String?
) {
    @set:JsonAnySetter
    var claims: Map<String, Any> = emptyMap()
}
