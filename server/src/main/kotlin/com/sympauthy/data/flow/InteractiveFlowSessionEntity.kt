package com.sympauthy.data.flow

import io.micronaut.data.annotation.GeneratedValue
import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.data.annotation.MappedProperty
import io.micronaut.data.model.DataType
import io.micronaut.serde.annotation.Serdeable
import java.time.LocalDateTime
import java.util.*

@Serdeable
@MappedEntity("interactive_flow_sessions")
class InteractiveFlowSessionEntity(
    /**
     * Optimistic-concurrency counter, incremented by every guarded lifecycle update.
     * [com.sympauthy.data.flow.InteractiveFlowSessionRepository] carries why it is a plain column
     * rather than a Micronaut Data `@Version` property.
     */
    val version: Long = 0,

    val steps: Array<String>,
    val flowType: String,
    val sessionDate: LocalDateTime,
    val flowId: String? = null,
    /**
     * A second copy of `interactive_flow_session_type_oauth2_authorize.client_id` /
     * `interactive_flow_session_step_confirm.client_id`, written in the same transaction as the record it
     * duplicates and never written again. No foreign key: a client is configuration rather than a table,
     * so a live session may name one the configuration no longer declares.
     */
    val initiatingClientId: String? = null,
    val expirationDate: LocalDateTime,

    val userId: UUID? = null,
    val signedUp: Boolean = false,

    val mfaPassedDate: LocalDateTime? = null,

    /**
     * Where and how the end-user is handed back to the flow's initiator, whatever way the session ends: the
     * URI and its type both set or both null, with the start request's `return_state` beside them.
     */
    val redirectUri: String? = null,
    val redirectType: String? = null,
    val returnState: String? = null,

    /**
     * The well-formed tags of the `ui_locales` the request starting the session carried, as it wrote them and
     * in its order. Empty where it carried none.
     */
    val uiLocales: Array<String> = emptyArray(),
    /**
     * What the pages last said of whether their browser can use a passkey, or null where they said nothing. Written
     * without moving [version]; [com.sympauthy.data.flow.InteractiveFlowSessionRepository.updatePasskeyUsable] says
     * why.
     */
    val passkeyUsable: Boolean? = null,

    val completedSteps: Array<String> = emptyArray(),
    /**
     * The name of the step the end-user went back to, which shows its page again until they submit it, or null.
     */
    val reopenedStep: String? = null,
    val completeDate: LocalDateTime? = null,

    val cancelDate: LocalDateTime? = null,

    val errorDate: LocalDateTime? = null,
    val errorDetailsId: String? = null,
    val errorDescriptionId: String? = null,
    @MappedProperty(type = DataType.JSON)
    val errorValues: Map<String, String>? = null,

    /**
     * The trace and span id of the request that started the session, both set or both null: null where that
     * request was not traced. Never written again; what links to it is `docs/design/telemetry.md`.
     */
    val startedByTraceId: String? = null,
    val startedBySpanId: String? = null,
) {
    @Id
    @GeneratedValue
    var id: UUID? = null
}
