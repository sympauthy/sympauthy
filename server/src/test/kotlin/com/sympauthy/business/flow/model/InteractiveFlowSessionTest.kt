package com.sympauthy.business.flow.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.util.*

class InteractiveFlowSessionTest {

    private fun ongoing(
        steps: List<InteractiveFlowStep>,
        initiatingStep: InteractiveFlowStep = steps.first(),
        version: Long = 0,
    ) = OnGoingInteractiveFlowSession(
        id = UUID.randomUUID(),
        steps = steps,
        initiatingStep = initiatingStep,
        initiatingClientId = null,
        uiLocales = emptyList(),
        flowId = null,
        expirationDate = LocalDateTime.now().plusMinutes(5),
        startedBy = null,
        handBack = null,
        sessionDate = LocalDateTime.now(),
        version = version,
        userId = null,
    )

    @Test
    fun `copy - Preserves the stored initiatingStep`() {
        val session = ongoing(
            steps = listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.MFA_ENROLLMENT),
            initiatingStep = InteractiveFlowStep.MFA_ENROLLMENT,
        )

        val copied = session.copy(userId = UUID.randomUUID())

        assertEquals(InteractiveFlowStep.MFA_ENROLLMENT, copied.initiatingStep)
    }

    @Test
    fun `copy - Preserves the current version when not overridden`() {
        val session = ongoing(listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE), version = 4)

        val copy = session.copy(userId = UUID.randomUUID())

        assertEquals(4L, copy.version)
    }

    @Test
    fun `copy - Overrides the version when provided`() {
        val session = ongoing(listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE), version = 4)

        val copy = session.copy(version = 5)

        assertEquals(5L, copy.version)
    }
}
