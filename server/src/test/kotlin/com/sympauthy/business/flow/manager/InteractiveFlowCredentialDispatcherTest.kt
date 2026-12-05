package com.sympauthy.business.flow.manager

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.model.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.SIGN_IN_ANY_ACCOUNT
import com.sympauthy.business.flow.model.VerifiedCredential
import com.sympauthy.business.provider.manager.ProviderClaimsManager
import com.sympauthy.business.securitycontext.edge.model.observedRequestOf
import io.mockk.coEvery
import io.mockk.coJustRun
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.util.UUID

/**
 * The sign-in and the sign-up share one component in the server. They are two here, so which of the two steps the
 * dispatch picked is what the test observes.
 */
@ExtendWith(MockKExtension::class)
class InteractiveFlowCredentialDispatcherTest {

    @MockK
    lateinit var providerClaimsManager: ProviderClaimsManager

    private val reauthenticationApplier = applierOf(InteractiveFlowStep.REAUTHENTICATION)
    private val signInApplier = applierOf(InteractiveFlowStep.SIGN_IN)
    private val signUpApplier = applierOf(InteractiveFlowStep.SIGN_UP)
    private val linkApplier = applierOf(InteractiveFlowStep.LINK_PROVIDER)

    private val dispatcher by lazy {
        InteractiveFlowCredentialDispatcher(
            handlerRegistry = InteractiveFlowHandlerRegistry(
                handlers = emptyList(),
                credentialAppliers = listOf(reauthenticationApplier, signInApplier, signUpApplier, linkApplier),
                flowTypeHandlers = emptyList()
            ),
            providerClaimsManager = providerClaimsManager
        )
    }

    private val observedRequest = observedRequestOf()
    private val password = VerifiedCredential.Password(user = mockk(), passwordId = UUID.randomUUID())
    private val providerIdentity = VerifiedCredential.ProviderIdentity(
        provider = mockk(),
        claims = mockk(),
        linkedUserInfo = null
    )

    /** The kinds the dispatch declared, in order; a kind left undeclared is the one the request opened with. */
    private val declaredKinds = mutableListOf<String?>()
    private val declareKind: (String?) -> Unit = { declaredKinds += it }

    private fun applierOf(step: InteractiveFlowStep) = mockk<InteractiveFlowCredentialApplier> {
        every { steps } returns setOf(step)
    }

    private fun session(userId: UUID?, vararg steps: InteractiveFlowStep) =
        mockk<OnGoingInteractiveFlowSession> {
            every { this@mockk.userId } returns userId
            every { this@mockk.steps } returns steps.toList()
        }

    private fun currentOf(step: InteractiveFlowStep, page: InteractiveFlowStepPage) =
        InteractiveFlowCurrentStep(step, page)

    private val reauthenticating = currentOf(
        InteractiveFlowStep.REAUTHENTICATION,
        InteractiveFlowStepPage.SignIn(userId = UUID.randomUUID(), signUpAllowed = false, passwordResetAllowed = false)
    )
    private val signingIn = currentOf(InteractiveFlowStep.SIGN_IN, SIGN_IN_ANY_ACCOUNT)
    private val signingUp = currentOf(InteractiveFlowStep.SIGN_UP, InteractiveFlowStepPage.SignUp)
    private val resettingPassword =
        currentOf(InteractiveFlowStep.PASSWORD_RESET_VALIDATION, InteractiveFlowStepPage.ResetPasswordValidate)
    private val linking =
        currentOf(InteractiveFlowStep.LINK_PROVIDER, InteractiveFlowStepPage.AuthorizeProvider("provider"))
    private val challenging =
        currentOf(InteractiveFlowStep.MFA_CHALLENGE, InteractiveFlowStepPage.MfaSelectionForChallenge)
    private val confirming = currentOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStepPage.Confirm)

    @Test
    fun `apply - Has the re-authentication prove the account it names where it is current`() = runTest {
        val session = session(
            null,
            InteractiveFlowStep.REAUTHENTICATION,
            InteractiveFlowStep.LINK_PROVIDER,
            InteractiveFlowStep.SIGN_IN
        )
        val proven = mockk<OnGoingInteractiveFlowSession>()
        coEvery { reauthenticationApplier.apply(session, password, observedRequest, declareKind) } returns proven

        val result = dispatcher.apply(session, reauthenticating, password, observedRequest, declareKind)

        assertSame(proven, result)
        coVerify(exactly = 0) { signInApplier.apply(any(), any(), any(), any()) }
    }

    @Test
    fun `apply - Has the sign-in establish an account where the session carries it and may take any`() = runTest {
        val session = session(
            null,
            InteractiveFlowStep.SIGN_IN,
            InteractiveFlowStep.CLAIMS,
            InteractiveFlowStep.CLAIMS_VALIDATION
        )
        val signedIn = mockk<OnGoingInteractiveFlowSession>()
        coEvery { signInApplier.apply(session, password, observedRequest, declareKind) } returns signedIn

        assertSame(signedIn, dispatcher.apply(session, signingIn, password, observedRequest, declareKind))
    }

    @Test
    fun `apply - Has the sign-up establish an account where the session carries it and may take any`() = runTest {
        val session = session(
            null,
            InteractiveFlowStep.SIGN_UP,
            InteractiveFlowStep.CLAIMS,
            InteractiveFlowStep.CLAIMS_VALIDATION
        )
        val signedUp = mockk<OnGoingInteractiveFlowSession>()
        coEvery { signUpApplier.apply(session, providerIdentity, observedRequest, declareKind) } returns signedUp

        assertSame(signedUp, dispatcher.apply(session, signingUp, providerIdentity, observedRequest, declareKind))
        coVerify(exactly = 0) { signInApplier.apply(any(), any(), any(), any()) }
    }

    @Test
    fun `apply - Has the sign-in establish an account while a password reset waits for its code`() = runTest {
        val session = session(
            null,
            InteractiveFlowStep.PASSWORD_RESET,
            InteractiveFlowStep.PASSWORD_RESET_VALIDATION,
            InteractiveFlowStep.PASSWORD_RESET_CHOICE,
            InteractiveFlowStep.SIGN_IN
        )
        val signedIn = mockk<OnGoingInteractiveFlowSession>()
        coEvery { signInApplier.apply(session, providerIdentity, observedRequest, declareKind) } returns signedIn

        val result = dispatcher.apply(session, resettingPassword, providerIdentity, observedRequest, declareKind)

        assertSame(signedIn, result)
    }

    @Test
    fun `apply - Leaves a session carrying no step to establish an account unchanged and declares no attempt`() =
        runTest {
            val session = session(null, InteractiveFlowStep.CONFIRM, InteractiveFlowStep.MFA_ENROLLMENT)

            val result = dispatcher.apply(session, confirming, password, observedRequest, declareKind)

            assertSame(session, result)
            assertEquals(listOf<String?>(null), declaredKinds)
            coVerify(exactly = 0) { signInApplier.apply(any(), any(), any(), any()) }
            coVerify(exactly = 0) { signUpApplier.apply(any(), any(), any(), any()) }
        }

    @Test
    fun `apply - Has the provider link link an identity where it is current on a fixed account`() = runTest {
        val session = session(UUID.randomUUID(), InteractiveFlowStep.LINK_PROVIDER)
        coEvery { linkApplier.apply(session, providerIdentity, observedRequest, declareKind) } returns session

        assertSame(session, dispatcher.apply(session, linking, providerIdentity, observedRequest, declareKind))
        coVerify { linkApplier.apply(session, providerIdentity, observedRequest, declareKind) }
    }

    @Test
    fun `apply - Leaves the session unchanged and declares no attempt where the provider link applies no password`() =
        runTest {
            val session = session(UUID.randomUUID(), InteractiveFlowStep.LINK_PROVIDER)
            coEvery { linkApplier.apply(session, password, observedRequest, declareKind) } returns null

            val result = dispatcher.apply(session, linking, password, observedRequest, declareKind)

            assertSame(session, result)
            assertEquals(listOf<String?>(null), declaredKinds)
        }

    @Test
    fun `apply - Leaves the session unchanged and declares no attempt on a fixed account under any other step`() =
        runTest {
            val session = session(UUID.randomUUID(), InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.MFA_CHALLENGE)

            val result = dispatcher.apply(session, challenging, password, observedRequest, declareKind)

            assertSame(session, result)
            assertEquals(listOf<String?>(null), declaredKinds)
            coVerify(exactly = 0) { signInApplier.apply(any(), any(), any(), any()) }
            coVerify(exactly = 0) { linkApplier.apply(any(), any(), any(), any()) }
        }

    @Test
    fun `apply - Leaves a session that may take no account unchanged where nothing is current`() = runTest {
        val session = session(UUID.randomUUID())

        assertSame(session, dispatcher.apply(session, null, providerIdentity, observedRequest, declareKind))
        assertEquals(listOf<String?>(null), declaredKinds)
    }

    @Test
    fun `checkProviderMayAuthorize - Asks the re-authentication where it is current`() = runTest {
        val session = session(null, InteractiveFlowStep.REAUTHENTICATION, InteractiveFlowStep.SIGN_IN)
        coJustRun { reauthenticationApplier.checkProviderMayAuthorize(session, PROVIDER_ID) }

        dispatcher.checkProviderMayAuthorize(session, reauthenticating, PROVIDER_ID)

        coVerify { reauthenticationApplier.checkProviderMayAuthorize(session, PROVIDER_ID) }
    }

    @Test
    fun `checkProviderMayAuthorize - Asks the step establishing an account where the session may take any`() =
        runTest {
            val session = session(null, InteractiveFlowStep.PASSWORD_RESET, InteractiveFlowStep.SIGN_UP)
            coJustRun { signUpApplier.checkProviderMayAuthorize(session, PROVIDER_ID) }

            dispatcher.checkProviderMayAuthorize(session, resettingPassword, PROVIDER_ID)

            coVerify { signUpApplier.checkProviderMayAuthorize(session, PROVIDER_ID) }
        }

    @Test
    fun `checkProviderMayAuthorize - Asks the provider link where it is current`() = runTest {
        val session = session(UUID.randomUUID(), InteractiveFlowStep.LINK_PROVIDER)
        val refusal = refusalOf("flow.link_provider.wrong_provider")
        coEvery { linkApplier.checkProviderMayAuthorize(session, PROVIDER_ID) } throws refusal

        val exception = assertThrows<BusinessException> {
            dispatcher.checkProviderMayAuthorize(session, linking, PROVIDER_ID)
        }

        assertSame(refusal, exception)
    }

    @Test
    fun `checkProviderMayAuthorize - Holds the provider to the session's account where no step answers`() =
        runTest {
            val userId = UUID.randomUUID()
            val session = session(userId, InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.MFA_CHALLENGE)
            coJustRun { providerClaimsManager.checkLinkedTo(userId, PROVIDER_ID) }

            dispatcher.checkProviderMayAuthorize(session, challenging, PROVIDER_ID)

            coVerify { providerClaimsManager.checkLinkedTo(userId, PROVIDER_ID) }
            coVerify(exactly = 0) { signInApplier.checkProviderMayAuthorize(any(), any()) }
        }

    @Test
    fun `checkProviderMayAuthorize - Holds a session holding no account to none where no step answers`() =
        runTest {
            val session = session(
                null,
                InteractiveFlowStep.CONFIRM,
                InteractiveFlowStep.REAUTHENTICATION,
                InteractiveFlowStep.LINK_PROVIDER
            )
            val refusal = refusalOf("provider.not_linked")
            coEvery { providerClaimsManager.checkLinkedTo(null, PROVIDER_ID) } throws refusal

            val exception = assertThrows<BusinessException> {
                dispatcher.checkProviderMayAuthorize(session, confirming, PROVIDER_ID)
            }

            assertSame(refusal, exception)
        }

    @Test
    fun `checkProviderMayAuthorize - Holds a session carrying no step to establish an account to none`() = runTest {
        val session = session(null, InteractiveFlowStep.CONFIRM, InteractiveFlowStep.MFA_ENROLLMENT)
        val refusal = refusalOf("provider.not_linked")
        coEvery { providerClaimsManager.checkLinkedTo(null, PROVIDER_ID) } throws refusal

        val exception = assertThrows<BusinessException> {
            dispatcher.checkProviderMayAuthorize(session, confirming, PROVIDER_ID)
        }

        assertSame(refusal, exception)
    }

    private fun refusalOf(detailsId: String) = BusinessException(
        recoverable = true,
        detailsId = detailsId,
        descriptionId = "description.$detailsId"
    )

    private companion object {
        const val PROVIDER_ID = "provider"
    }
}
