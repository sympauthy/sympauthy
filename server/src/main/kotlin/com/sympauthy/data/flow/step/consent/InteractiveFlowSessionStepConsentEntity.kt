package com.sympauthy.data.flow.step.consent

import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.serde.annotation.Serdeable
import java.time.LocalDateTime
import java.util.*

@Serdeable
@MappedEntity("interactive_flow_session_step_consent")
class InteractiveFlowSessionStepConsentEntity(
    @get:Id
    val sessionId: UUID,
    /** The scopes the consent page asked about when the end-user accepted them. */
    val scopes: Array<String>,
    val acceptedAt: LocalDateTime,
)
