package com.sympauthy.data.flow

import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.serde.annotation.Serdeable
import java.time.LocalDateTime
import java.util.*

@Serdeable
@MappedEntity("interactive_flow_session_passkey_challenge")
class InteractiveFlowSessionPasskeyChallengeEntity(
    @get:Id
    val sessionId: UUID,
    val challenge: ByteArray,
    val creationDate: LocalDateTime
)
