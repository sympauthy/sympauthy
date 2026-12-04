package com.sympauthy.business.flow.manager

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.model.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.model.InteractiveFlowPurpose
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.VerifiedCredential
import com.sympauthy.business.provider.manager.ProviderClaimsManager
import com.sympauthy.business.provider.model.ProviderUserInfo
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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.util.UUID

@ExtendWith(MockKExtension::class)
class InteractiveFlowCredentialDispatcherTest {

    @MockK
    lateinit var providerClaimsManager: ProviderClaimsManager

    private val reauthenticationApplier = applierOf(InteractiveFlowPurpose.REAUTHENTICATION)
    private val authorizationApplier = applierOf(InteractiveFlowPurpose.OAUTH2_AUTHORIZE)
    private val linkApplier = applierOf(InteractiveFlowPurpose.LINK_PROVIDER)

    private val dispatcher by lazy {
        InteractiveFlowCredentialDispatcher(
            purposeRegistry = InteractiveFlowPurposeRegistry(
                handlers = emptyList(),
                credentialAppliers = listOf(reauthenticationApplier, authorizationApplier, linkApplier)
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

    private fun applierOf(purpose: InteractiveFlowPurpose) = mockk<InteractiveFlowCredentialApplier> {
        every { this@mockk.purpose } returns purpose
    }

    private fun session(userId: UUID?, vararg purposes: InteractiveFlowPurpose) =
        mockk<OnGoingInteractiveFlowSession> {
            every { this@mockk.userId } returns userId
            every { this@mockk.purposes } returns purposes.toList()
        }

    private fun currentOf(purpose: InteractiveFlowPurpose, step: InteractiveFlowStep) =
        InteractiveFlowCurrentStep(purpose, step)

    private val reauthenticating = currentOf(
        InteractiveFlowPurpose.REAUTHENTICATION,
        InteractiveFlowStep.SignIn(userId = UUID.randomUUID(), signUpAllowed = false, passwordResetAllowed = false)
    )
    private val signingIn = currentOf(InteractiveFlowPurpose.OAUTH2_AUTHORIZE, InteractiveFlowStep.SignIn.ANY_ACCOUNT)
    private val resettingPassword =
        currentOf(InteractiveFlowPurpose.PASSWORD_RESET, InteractiveFlowStep.ResetPasswordValidate)
    private val linking =
        currentOf(InteractiveFlowPurpose.LINK_PROVIDER, InteractiveFlowStep.AuthorizeProvider("provider"))
    private val challenging =
        currentOf(InteractiveFlowPurpose.MFA_CHALLENGE, InteractiveFlowStep.MfaSelectionForChallenge)

    @Test
    fun `apply - Has the re-authentication prove the account it names where it is current`() = runTest {
        val session = session(
            null,
            InteractiveFlowPurpose.REAUTHENTICATION,
            InteractiveFlowPurpose.LINK_PROVIDER,
            InteractiveFlowPurpose.OAUTH2_AUTHORIZE
        )
        val proven = mockk<OnGoingInteractiveFlowSession>()
        coEvery { reauthenticationApplier.apply(session, password, observedRequest, declareKind) } returns proven

        val result = dispatcher.apply(session, reauthenticating, password, observedRequest, declareKind)

        assertSame(proven, result)
        coVerify(exactly = 0) { authorizationApplier.apply(any(), any(), any(), any()) }
    }

    @Test
    fun `apply - Has the authorization establish an account where the session may take any`() = runTest {
        val session = session(null, InteractiveFlowPurpose.OAUTH2_AUTHORIZE)
        val signedIn = mockk<OnGoingInteractiveFlowSession>()
        coEvery { authorizationApplier.apply(session, password, observedRequest, declareKind) } returns signedIn

        assertSame(signedIn, dispatcher.apply(session, signingIn, password, observedRequest, declareKind))
    }

    @Test
    fun `apply - Has the authorization establish an account while a password reset waits for its code`() = runTest {
        val session = session(null, InteractiveFlowPurpose.PASSWORD_RESET, InteractiveFlowPurpose.OAUTH2_AUTHORIZE)
        val signedIn = mockk<OnGoingInteractiveFlowSession>()
        coEvery {
            authorizationApplier.apply(session, providerIdentity, observedRequest, declareKind)
        } returns signedIn

        val result = dispatcher.apply(session, resettingPassword, providerIdentity, observedRequest, declareKind)

        assertSame(signedIn, result)
    }

    @Test
    fun `apply - Has the provider link link an identity where it is current on a fixed account`() = runTest {
        val session = session(UUID.randomUUID(), InteractiveFlowPurpose.LINK_PROVIDER)
        coEvery { linkApplier.apply(session, providerIdentity, observedRequest, declareKind) } returns session

        assertSame(session, dispatcher.apply(session, linking, providerIdentity, observedRequest, declareKind))
        coVerify { linkApplier.apply(session, providerIdentity, observedRequest, declareKind) }
    }

    @Test
    fun `apply - Leaves the session unchanged and declares no attempt where the provider link applies no password`() =
        runTest {
            val session = session(UUID.randomUUID(), InteractiveFlowPurpose.LINK_PROVIDER)
            coEvery { linkApplier.apply(session, password, observedRequest, declareKind) } returns null

            val result = dispatcher.apply(session, linking, password, observedRequest, declareKind)

            assertSame(session, result)
            assertEquals(listOf<String?>(null), declaredKinds)
        }

    @Test
    fun `apply - Leaves the session unchanged and declares no attempt on a fixed account under any other purpose`() =
        runTest {
            val session = session(UUID.randomUUID(), InteractiveFlowPurpose.OAUTH2_AUTHORIZE)

            val result = dispatcher.apply(session, challenging, password, observedRequest, declareKind)

            assertSame(session, result)
            assertEquals(listOf<String?>(null), declaredKinds)
            coVerify(exactly = 0) { authorizationApplier.apply(any(), any(), any(), any()) }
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
        val session = session(null, InteractiveFlowPurpose.REAUTHENTICATION, InteractiveFlowPurpose.OAUTH2_AUTHORIZE)
        coJustRun { reauthenticationApplier.checkProviderMayAuthorize(session, "provider") }

        dispatcher.checkProviderMayAuthorize(session, reauthenticating, "provider")

        coVerify { reauthenticationApplier.checkProviderMayAuthorize(session, "provider") }
    }

    @Test
    fun `checkProviderMayAuthorize - Asks the authorization where the session may take any account`() = runTest {
        val session = session(null, InteractiveFlowPurpose.PASSWORD_RESET, InteractiveFlowPurpose.OAUTH2_AUTHORIZE)
        coJustRun { authorizationApplier.checkProviderMayAuthorize(session, "provider") }

        dispatcher.checkProviderMayAuthorize(session, resettingPassword, "provider")

        coVerify { authorizationApplier.checkProviderMayAuthorize(session, "provider") }
    }

    @Test
    fun `checkProviderMayAuthorize - Asks the provider link where it is current`() = runTest {
        val session = session(UUID.randomUUID(), InteractiveFlowPurpose.LINK_PROVIDER)
        val refusal = BusinessException(
            recoverable = true,
            detailsId = "flow.link_provider.wrong_provider",
            descriptionId = "description.flow.link_provider.wrong_provider"
        )
        coEvery { linkApplier.checkProviderMayAuthorize(session, "provider") } throws refusal

        val exception = assertThrows<BusinessException> {
            dispatcher.checkProviderMayAuthorize(session, linking, "provider")
        }

        assertSame(refusal, exception)
    }

    @Test
    fun `checkProviderMayAuthorize - Lets a provider linked to the session's account prove it otherwise`() =
        runTest {
            val userId = UUID.randomUUID()
            val session = session(userId, InteractiveFlowPurpose.OAUTH2_AUTHORIZE)
            coEvery { providerClaimsManager.findByUserIdAndProviderIdOrNull(userId, "provider") } returns
                mockk<ProviderUserInfo>()

            assertDoesNotThrow { dispatcher.checkProviderMayAuthorize(session, challenging, "provider") }
        }

    @Test
    fun `checkProviderMayAuthorize - Refuses a provider not linked to the session's account otherwise`() =
        runTest {
            val userId = UUID.randomUUID()
            val session = session(userId, InteractiveFlowPurpose.OAUTH2_AUTHORIZE)
            coEvery { providerClaimsManager.findByUserIdAndProviderIdOrNull(userId, "provider") } returns null

            val exception = assertThrows<BusinessException> {
                dispatcher.checkProviderMayAuthorize(session, challenging, "provider")
            }

            assertEquals("flow.reauthentication.provider_not_linked", exception.detailsId)
            assertTrue(exception.recoverable)
        }

    @Test
    fun `checkProviderMayAuthorize - Refuses every provider to a session holding no account otherwise`() =
        runTest {
            val session = session(
                null,
                InteractiveFlowPurpose.CONFIRM,
                InteractiveFlowPurpose.REAUTHENTICATION,
                InteractiveFlowPurpose.LINK_PROVIDER
            )
            val confirming = currentOf(InteractiveFlowPurpose.CONFIRM, InteractiveFlowStep.Confirm)

            val exception = assertThrows<BusinessException> {
                dispatcher.checkProviderMayAuthorize(session, confirming, "provider")
            }

            assertEquals("flow.reauthentication.provider_not_linked", exception.detailsId)
            assertTrue(exception.recoverable)
            coVerify(exactly = 0) { providerClaimsManager.findByUserIdAndProviderIdOrNull(any(), any()) }
        }
}
