package com.sympauthy.data.flow.step.reauthentication

import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.serde.annotation.Serdeable
import java.time.LocalDateTime
import java.util.*

@Serdeable
@MappedEntity("interactive_flow_session_step_reauthentication")
data class InteractiveFlowSessionStepReauthenticationEntity(
    @get:Id
    val sessionId: UUID,
    val userId: UUID,
    val primaryCredentialProvenDate: LocalDateTime? = null,
    /**
     * Identifier of the passkey that proved the account, null where another credential proved it or none has yet.
     */
    val passkeyId: UUID? = null,
)
