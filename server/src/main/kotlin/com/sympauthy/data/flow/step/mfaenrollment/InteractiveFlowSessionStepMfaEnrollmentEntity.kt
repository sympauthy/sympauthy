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
    val secondChoiceSkippedDate: LocalDateTime? = null,
    /**
     * When the first choice was passed over because the browser could use none of the methods it offered, unset again
     * where the end-user skips it themselves. Kept because what the pages say of their browser may change afterwards,
     * and going back passes over a choice passed over whatever they say then.
     */
    val firstChoicePassedOverDate: LocalDateTime? = null
)
