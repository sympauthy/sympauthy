package com.sympauthy.data.flow.provider

import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.serde.annotation.Serdeable
import java.time.LocalDateTime
import java.util.*

@Serdeable
@MappedEntity("interactive_flow_session_provider")
data class InteractiveFlowSessionProviderEntity(
    @get:Id
    val sessionId: UUID,
    val providerId: String,
    val providerNonceJsonWebTokenId: UUID? = null,
    val providerCodeVerifier: String,
    val redirectDate: LocalDateTime,
)
