package com.sympauthy.data.flow.step.mfaenrollment

import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.serde.annotation.Serdeable
import java.time.LocalDateTime
import java.util.*

@Serdeable
@MappedEntity("interactive_flow_session_step_mfa_enrollment")
data class InteractiveFlowSessionStepMfaEnrollmentEntity(
    @get:Id
    val sessionId: UUID,
    val secondChoiceSkippedDate: LocalDateTime
)
