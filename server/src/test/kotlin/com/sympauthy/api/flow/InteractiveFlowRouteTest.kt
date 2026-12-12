package com.sympauthy.api.flow

import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.business.flow.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowType
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.SIGN_IN_ANY_ACCOUNT
import com.sympauthy.business.mfa.MfaMethodType
import io.mockk.every
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI
import java.util.UUID

@ExtendWith(MockKExtension::class)
class InteractiveFlowRouteTest {

    private val signInPage = URI.create("https://flow.example.com/sign-in")
    private val signUpPage = URI.create("https://flow.example.com/sign-up")

    private fun flow(signUpUri: URI?) = mockk<InteractiveFlow> {
        every { this@mockk.signUpUri } returns signUpUri
        every { signInUri } returns signInPage
        every { signUpStepUri } answers { callOriginal() }
    }

    private fun session(vararg steps: InteractiveFlowStep) = mockk<OnGoingInteractiveFlowSession> {
        every { this@mockk.steps } returns steps.toList()
    }

    private fun served(
        current: InteractiveFlowCurrentStep,
        session: OnGoingInteractiveFlowSession,
        flow: InteractiveFlow,
        enabledMethodTypes: List<MfaMethodType> = MfaMethodType.entries
    ) = InteractiveFlowRoute.servedOn(current, session, flow) { enabledMethodTypes }

    private val resetCodeStep = InteractiveFlowCurrentStep(
        InteractiveFlowStep.PASSWORD_RESET_VALIDATION,
        InteractiveFlowStepPage.ResetPasswordValidate,
        mockk()
    )

    @Test
    fun `servedOn - Serves the sign-up, the reset and the providers beside a sign-in allowing them`() {
        val served = served(
            InteractiveFlowCurrentStep(InteractiveFlowStep.SIGN_IN, SIGN_IN_ANY_ACCOUNT, mockk()),
            mockk(),
            mockk()
        )

        assertEquals(
            setOf(
                InteractiveFlowRoute.SIGN_IN,
                InteractiveFlowRoute.SIGN_UP,
                InteractiveFlowRoute.PASSWORD_RESET,
                InteractiveFlowRoute.PROVIDER_AUTHORIZE
            ),
            served
        )
    }

    @Test
    fun `servedOn - Serves neither the sign-up nor the reset beside a re-authentication`() {
        val served = served(
            InteractiveFlowCurrentStep(
                InteractiveFlowStep.REAUTHENTICATION,
                InteractiveFlowStepPage.SignIn(UUID.randomUUID(), signUpAllowed = false, passwordResetAllowed = false),
                mockk()
            ),
            mockk(),
            mockk()
        )

        assertEquals(setOf(InteractiveFlowRoute.SIGN_IN, InteractiveFlowRoute.PROVIDER_AUTHORIZE), served)
    }

    @Test
    fun `servedOn - Serves the sign-up on the sign-in route only where the flow declares no sign-up page`() {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val signUp = InteractiveFlowCurrentStep(InteractiveFlowStep.SIGN_UP, InteractiveFlowStepPage.SignUp, session)

        assertEquals(
            setOf(
                InteractiveFlowRoute.SIGN_UP,
                InteractiveFlowRoute.PASSWORD_RESET,
                InteractiveFlowRoute.PROVIDER_AUTHORIZE
            ),
            served(signUp, session, flow(signUpPage))
        )
        assertEquals(
            setOf(
                InteractiveFlowRoute.SIGN_UP,
                InteractiveFlowRoute.SIGN_IN,
                InteractiveFlowRoute.PASSWORD_RESET,
                InteractiveFlowRoute.PROVIDER_AUTHORIZE
            ),
            served(signUp, session, flow(null))
        )
    }

    @Test
    fun `servedOn - Serves the sign-in beside the reset code of a session signing in`() {
        val served = served(
            resetCodeStep,
            session(
                InteractiveFlowStep.PASSWORD_RESET,
                InteractiveFlowStep.PASSWORD_RESET_VALIDATION,
                InteractiveFlowStep.PASSWORD_RESET_CHOICE,
                InteractiveFlowStep.SIGN_IN
            ),
            mockk()
        )

        assertEquals(
            setOf(
                InteractiveFlowRoute.PASSWORD_RESET_VALIDATION,
                InteractiveFlowRoute.SIGN_IN,
                InteractiveFlowRoute.SIGN_UP,
                InteractiveFlowRoute.PASSWORD_RESET,
                InteractiveFlowRoute.PROVIDER_AUTHORIZE
            ),
            served
        )
    }

    @Test
    fun `servedOn - Serves no sign-in beside the reset code of an invitation the sign-up page serves`() {
        val served = served(
            resetCodeStep,
            session(
                InteractiveFlowStep.PASSWORD_RESET,
                InteractiveFlowStep.PASSWORD_RESET_VALIDATION,
                InteractiveFlowStep.PASSWORD_RESET_CHOICE,
                InteractiveFlowStep.SIGN_UP
            ),
            flow(signUpPage)
        )

        assertEquals(
            setOf(
                InteractiveFlowRoute.PASSWORD_RESET_VALIDATION,
                InteractiveFlowRoute.SIGN_UP,
                InteractiveFlowRoute.PASSWORD_RESET,
                InteractiveFlowRoute.PROVIDER_AUTHORIZE
            ),
            served
        )
    }

    @Test
    fun `servedOn - Serves a method beside its choice, and nothing beside the method`() {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val flow = mockk<InteractiveFlow>()

        assertEquals(
            setOf(
                InteractiveFlowRoute.MFA_CHALLENGE,
                InteractiveFlowRoute.TOTP_CHALLENGE,
                InteractiveFlowRoute.PASSKEY_CHALLENGE
            ),
            served(
                InteractiveFlowCurrentStep(
                    InteractiveFlowStep.MFA_CHALLENGE,
                    InteractiveFlowStepPage.MfaSelectionForChallenge,
                    session
                ),
                session,
                flow
            )
        )
        assertEquals(
            setOf(InteractiveFlowRoute.TOTP_CHALLENGE),
            served(
                InteractiveFlowCurrentStep(
                    InteractiveFlowStep.TOTP_CHALLENGE,
                    InteractiveFlowStepPage.MfaTotpChallenge,
                    session
                ),
                session,
                flow
            )
        )
    }

    @Test
    fun `servedOn - Serves the claims beside their validation, and nothing beside the claims`() {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val flow = mockk<InteractiveFlow>()

        assertEquals(
            setOf(InteractiveFlowRoute.CLAIMS_VALIDATION, InteractiveFlowRoute.CLAIMS),
            served(
                InteractiveFlowCurrentStep(
                    InteractiveFlowStep.CLAIMS_VALIDATION,
                    InteractiveFlowStepPage.ValidateClaims(null),
                    session
                ),
                session,
                flow
            )
        )
        assertEquals(
            setOf(InteractiveFlowRoute.CLAIMS),
            served(
                InteractiveFlowCurrentStep(InteractiveFlowStep.CLAIMS, InteractiveFlowStepPage.CollectClaims, session),
                session,
                flow
            )
        )
    }

    @Test
    fun `servedOn - Serves beside the choice of a method to enroll each method the session has not enrolled`() {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { steps } returns listOf(
                InteractiveFlowStep.SIGN_UP,
                InteractiveFlowStep.MFA_ENROLLMENT,
                InteractiveFlowStep.PASSKEY_ENROLLMENT
            )
            every { flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        }

        assertEquals(
            setOf(InteractiveFlowRoute.MFA_ENROLLMENT, InteractiveFlowRoute.TOTP_ENROLLMENT),
            served(
                InteractiveFlowCurrentStep(
                    InteractiveFlowStep.MFA_ENROLLMENT,
                    InteractiveFlowStepPage.MfaSelectionForEnrollment,
                    session
                ),
                session,
                mockk()
            )
        )
    }

    @Test
    fun `servedOn - Serves no passkey enrollment beside an enrollment a client or an administrator started`() {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { steps } returns listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.MFA_ENROLLMENT)
            every { flowType } returns InteractiveFlowType.MFA_ENROLLMENT
        }

        assertEquals(
            setOf(InteractiveFlowRoute.MFA_ENROLLMENT, InteractiveFlowRoute.TOTP_ENROLLMENT),
            served(
                InteractiveFlowCurrentStep(
                    InteractiveFlowStep.MFA_ENROLLMENT,
                    InteractiveFlowStepPage.MfaSelectionForEnrollment,
                    session
                ),
                session,
                mockk()
            )
        )
    }

    @Test
    fun `servedOn - Serves no method turned off beside either choice`() {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { steps } returns listOf(InteractiveFlowStep.SIGN_UP, InteractiveFlowStep.MFA_ENROLLMENT)
            every { flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        }

        assertEquals(
            setOf(InteractiveFlowRoute.MFA_ENROLLMENT, InteractiveFlowRoute.PASSKEY_ENROLLMENT),
            served(
                InteractiveFlowCurrentStep(
                    InteractiveFlowStep.MFA_ENROLLMENT,
                    InteractiveFlowStepPage.MfaSelectionForEnrollment,
                    session
                ),
                session,
                mockk(),
                listOf(MfaMethodType.PASSKEY)
            )
        )
        assertEquals(
            setOf(InteractiveFlowRoute.MFA_CHALLENGE, InteractiveFlowRoute.PASSKEY_CHALLENGE),
            served(
                InteractiveFlowCurrentStep(
                    InteractiveFlowStep.MFA_CHALLENGE,
                    InteractiveFlowStepPage.MfaSelectionForChallenge,
                    session
                ),
                session,
                mockk(),
                listOf(MfaMethodType.PASSKEY)
            )
        )
    }
}
