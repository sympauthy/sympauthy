package com.sympauthy.api.flow

import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "What frames every step of an interactive flow session, for the UI to read before drawing any " +
        "of them. Empty when the `state` resolves to no interactive flow session."
)
@Serdeable
data class SessionContextResource(
    @get:Schema(
        description = "Client the interactive flow session was started for, for the UI to name. Absent when an " +
            "administrator started it, or when nothing named a client."
    )
    @get:JsonProperty("client")
    val client: ClientReferenceResource? = null,

    @get:ArraySchema(
        arraySchema = Schema(
            name = "ui_locales",
            description = "Languages the end-user prefers the flow to be shown in, most preferred first: the " +
                "well-formed BCP47 language tags of the `ui_locales` the authorization request carried, as the " +
                "client wrote them and in its order. This server picks no language from them: it writes its own " +
                "messages in the language each request names in `Accept-Language`, so the UI sends the one it " +
                "chose from them. Absent when the authorization request carried no well-formed tag, or when no " +
                "authorization request started the interactive flow session."
        ),
        schema = Schema(type = "string")
    )
    @get:JsonProperty("ui_locales")
    val uiLocales: List<String>? = null,

    @get:Schema(
        description = "Whether the browser the UI runs in can use a passkey, as the UI last said it with " +
            "`PATCH /api/v1/flow/context`. Where it is `false`, no step offers a passkey. Absent when the UI said " +
            "nothing, which is taken as a browser that can."
    )
    @get:JsonProperty("passkey")
    val passkey: Boolean? = null
)
