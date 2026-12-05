package com.sympauthy.data.model.flow.step.linkprovider

import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.serde.annotation.Serdeable
import java.util.*

@Serdeable
@MappedEntity("interactive_flow_session_step_link_provider")
data class InteractiveFlowSessionStepLinkProviderEntity(
    @get:Id
    val sessionId: UUID,
    val providerId: String,
    val subject: String? = null,
)
