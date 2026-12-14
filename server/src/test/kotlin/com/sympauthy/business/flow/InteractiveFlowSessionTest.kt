package com.sympauthy.business.flow

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.util.*

class InteractiveFlowSessionTest {

    private fun ongoing(
        steps: List<InteractiveFlowStep>,
        flowType: InteractiveFlowType = InteractiveFlowType.OAUTH2_AUTHORIZE,
        version: Long = 0,
    ) = OnGoingInteractiveFlowSession(
        id = UUID.randomUUID(),
        steps = steps,
        flowType = flowType,
        initiatingClientId = null,
        uiLocales = emptyList(),
        flowId = null,
        expirationDate = LocalDateTime.now().plusMinutes(5),
        startedBy = null,
        passkeyUsable = null,
        handBack = null,
        sessionDate = LocalDateTime.now(),
        version = version,
        userId = null,
    )

    private fun failed(steps: List<InteractiveFlowStep>) = FailedInteractiveFlowSession(
        id = UUID.randomUUID(),
        steps = steps,
        flowType = InteractiveFlowType.OAUTH2_AUTHORIZE,
        initiatingClientId = null,
        uiLocales = emptyList(),
        flowId = null,
        expirationDate = LocalDateTime.now().plusMinutes(5),
        startedBy = null,
        passkeyUsable = null,
        handBack = null,
        errorDetailsId = "some.error",
        errorDate = LocalDateTime.now(),
    )

    @Test
    fun `copy - Preserves the stored flowType`() {
        val session = ongoing(
            steps = listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.MFA_ENROLLMENT),
            flowType = InteractiveFlowType.MFA_ENROLLMENT,
        )

        val copied = session.copy(userId = UUID.randomUUID())

        assertEquals(InteractiveFlowType.MFA_ENROLLMENT, copied.flowType)
    }

    @Test
    fun `copy - Preserves the current version when not overridden`() {
        val session = ongoing(listOf(InteractiveFlowStep.SIGN_IN), version = 4)

        val copy = session.copy(userId = UUID.randomUUID())

        assertEquals(4L, copy.version)
    }

    @Test
    fun `copy - Overrides the version when provided`() {
        val session = ongoing(listOf(InteractiveFlowStep.SIGN_IN), version = 4)

        val copy = session.copy(version = 5)

        assertEquals(5L, copy.version)
    }

    @Test
    fun `establishingStepOrNull - Answers the sign-in a session carries, wherever it stands in the steps`() {
        val session = ongoing(
            listOf(
                InteractiveFlowStep.PASSWORD_RESET,
                InteractiveFlowStep.PASSWORD_RESET_VALIDATION,
                InteractiveFlowStep.PASSWORD_RESET_CHOICE,
                InteractiveFlowStep.SIGN_IN,
                InteractiveFlowStep.CLAIMS,
            )
        )

        assertEquals(InteractiveFlowStep.SIGN_IN, session.establishingStepOrNull)
    }

    @Test
    fun `establishingStepOrNull - Answers the sign-up a session carries`() {
        val session = ongoing(listOf(InteractiveFlowStep.SIGN_UP, InteractiveFlowStep.CLAIMS))

        assertEquals(InteractiveFlowStep.SIGN_UP, session.establishingStepOrNull)
    }

    @Test
    fun `establishingStepOrNull - Answers for a session that is no longer ongoing`() {
        val session = failed(listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.CLAIMS))

        assertEquals(InteractiveFlowStep.SIGN_IN, session.establishingStepOrNull)
    }

    @Test
    fun `establishingStepOrNull - Answers null for a session carrying neither the sign-in nor the sign-up`() {
        val session = ongoing(
            listOf(
                InteractiveFlowStep.CONFIRM,
                InteractiveFlowStep.REAUTHENTICATION,
                InteractiveFlowStep.MFA_ENROLLMENT,
            ),
            flowType = InteractiveFlowType.MFA_ENROLLMENT,
        )

        assertNull(session.establishingStepOrNull)
    }
}
