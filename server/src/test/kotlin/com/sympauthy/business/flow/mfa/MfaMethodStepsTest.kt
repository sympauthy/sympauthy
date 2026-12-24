package com.sympauthy.business.flow.mfa

import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowType
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.util.*

class MfaMethodStepsTest {

    private fun sessionOf(vararg steps: InteractiveFlowStep, mfaPassed: Boolean = true) = OnGoingInteractiveFlowSession(
        id = UUID.randomUUID(),
        steps = listOf(*steps),
        flowType = InteractiveFlowType.OAUTH2_AUTHORIZE,
        initiatingClientId = null,
        uiLocales = emptyList(),
        flowId = null,
        expirationDate = LocalDateTime.now().plusMinutes(5),
        startedBy = null,
        passkeyUsable = null,
        handBack = null,
        sessionDate = LocalDateTime.now(),
        userId = UUID.randomUUID(),
        mfaPassedDate = LocalDateTime.now().takeIf { mfaPassed },
    )

    @Test
    fun `secondFactorProven - Prove none where the session has not passed its MFA step`() {
        val session = sessionOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.MFA_CHALLENGE, mfaPassed = false)

        assertFalse(session.secondFactorProven)
    }

    @Test
    fun `secondFactorProven - Prove one where a passkey signed the session in, with no MFA step after it`() {
        assertTrue(sessionOf(InteractiveFlowStep.SIGN_IN).secondFactorProven)
    }

    @Test
    fun `secondFactorProven - Prove one where a method answered the challenge`() {
        val session = sessionOf(
            InteractiveFlowStep.SIGN_IN,
            InteractiveFlowStep.MFA_CHALLENGE,
            InteractiveFlowStep.TOTP_CHALLENGE
        )

        assertTrue(session.secondFactorProven)
    }

    @Test
    fun `secondFactorProven - Prove one where a challenge was answered beside a choice to enroll`() {
        val session = sessionOf(
            InteractiveFlowStep.REAUTHENTICATION,
            InteractiveFlowStep.MFA_CHALLENGE,
            InteractiveFlowStep.TOTP_CHALLENGE,
            InteractiveFlowStep.MFA_ENROLLMENT
        )

        assertTrue(session.secondFactorProven)
    }

    @Test
    fun `secondFactorProven - Prove one where a method was enrolled from the choice`() {
        val session = sessionOf(
            InteractiveFlowStep.SIGN_UP,
            InteractiveFlowStep.MFA_ENROLLMENT,
            InteractiveFlowStep.PASSKEY_ENROLLMENT
        )

        assertTrue(session.secondFactorProven)
    }

    @Test
    fun `secondFactorProven - Prove none where the choice of a method to enroll was skipped or passed over`() {
        val session = sessionOf(InteractiveFlowStep.SIGN_UP, InteractiveFlowStep.MFA_ENROLLMENT)

        assertFalse(session.secondFactorProven)
    }
}
