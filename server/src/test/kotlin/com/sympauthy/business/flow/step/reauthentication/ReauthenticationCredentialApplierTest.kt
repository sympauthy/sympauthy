package com.sympauthy.business.flow.step.reauthentication

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.InteractiveFlowSignInRecorder
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.VerifiedCredential
import com.sympauthy.business.provider.EnabledProvider
import com.sympauthy.business.provider.ProviderClaimsManager
import com.sympauthy.business.provider.ProviderUserInfo
import com.sympauthy.business.provider.RawProviderClaims
import com.sympauthy.business.securitycontext.edge.observedRequestOf
import com.sympauthy.business.user.User
import io.mockk.coEvery
import io.mockk.coJustRun
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.UUID

@ExtendWith(MockKExtension::class)
class ReauthenticationCredentialApplierTest {

    @MockK
    lateinit var reauthenticationManager: ReauthenticationInteractiveFlowStepManager

    @MockK
    lateinit var providerClaimsManager: ProviderClaimsManager

    @MockK(relaxed = true)
    lateinit var signInRecorder: InteractiveFlowSignInRecorder

    @InjectMockKs
    lateinit var applier: ReauthenticationCredentialApplier

    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val observedRequest = observedRequestOf()
    private val accountId = UUID.randomUUID()
    private val reauthentication = InteractiveFlowSessionStepReauthentication(
        sessionId = UUID.randomUUID(),
        userId = accountId
    )
    private val provider = mockk<EnabledProvider> { every { id } returns "provider" }
    private val claims = RawProviderClaims(subject = "subject")

    /** The kinds applying a credential declared; a re-authentication declares none, staying a sign-in. */
    private val declaredKinds = mutableListOf<String?>()
    private val declareKind: (String?) -> Unit = { declaredKinds += it }

    private fun passwordOf(userId: UUID) = VerifiedCredential.Password(
        user = mockk<User> { every { id } returns userId },
        passwordId = UUID.randomUUID()
    )

    private fun identityLinkedTo(userId: UUID?) = VerifiedCredential.ProviderIdentity(
        provider = provider,
        claims = claims,
        linkedUserInfo = userId?.let { linkedId ->
            mockk<ProviderUserInfo> { every { this@mockk.userId } returns linkedId }
        }
    )

    @Test
    fun `checkProviderMayAuthorize - Hold the provider to the account the gate names`() = runTest {
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns reauthentication
        coJustRun { providerClaimsManager.checkLinkedTo(accountId, "provider") }

        applier.checkProviderMayAuthorize(session, "provider")

        coVerify { providerClaimsManager.checkLinkedTo(accountId, "provider") }
    }

    @Test
    fun `checkProviderMayAuthorize - Hold a session with no re-authentication record to no account`() = runTest {
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns null
        coJustRun { providerClaimsManager.checkLinkedTo(null, "provider") }

        applier.checkProviderMayAuthorize(session, "provider")

        coVerify { providerClaimsManager.checkLinkedTo(null, "provider") }
    }

    @Test
    fun `apply - Record the proof of the named account with its password`() = runTest {
        val password = passwordOf(accountId)
        val proven = mockk<OnGoingInteractiveFlowSession>()
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns reauthentication
        coEvery {
            reauthenticationManager.markAccountProven(session, reauthentication, password.passwordId, observedRequest)
        } returns proven

        val result = applier.apply(session, password, observedRequest, declareKind)

        assertSame(proven, result)
        assertTrue(declaredKinds.isEmpty())
    }

    @Test
    fun `apply - Refuse the password of another account, proving nothing`() = runTest {
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns reauthentication

        val exception = assertThrows<BusinessException> {
            applier.apply(session, passwordOf(UUID.randomUUID()), observedRequest, declareKind)
        }

        assertEquals("flow.reauthentication.wrong_account", exception.detailsId)
        assertTrue(exception.recoverable)
        coVerify(exactly = 0) { reauthenticationManager.markAccountProven(any(), any(), any(), any()) }
    }

    @Test
    fun `apply - Record the proof of the named account with a provider linked to it, refreshing its claims`() =
        runTest {
            val identity = identityLinkedTo(accountId)
            val proven = mockk<OnGoingInteractiveFlowSession>()
            coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns reauthentication
            coJustRun { providerClaimsManager.refreshUserInfo(identity.linkedUserInfo!!, claims) }
            coEvery {
                reauthenticationManager.markAccountProven(session, reauthentication, null, observedRequest)
            } returns proven

            val result = applier.apply(session, identity, observedRequest, declareKind)

            assertSame(proven, result)
            coVerify { providerClaimsManager.refreshUserInfo(identity.linkedUserInfo!!, claims) }
        }

    @Test
    fun `apply - Record the proof of the named account at the moment the provider states`() = runTest {
        val authenticatedAt = LocalDateTime.now().minusMinutes(3)
        val identity = identityLinkedTo(accountId).copy(authenticationDate = authenticatedAt)
        val proven = mockk<OnGoingInteractiveFlowSession>()
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns reauthentication
        coJustRun { providerClaimsManager.refreshUserInfo(identity.linkedUserInfo!!, claims) }
        coEvery {
            reauthenticationManager.markAccountProven(
                session,
                reauthentication,
                passwordId = null,
                observedRequest = observedRequest,
                authenticationDate = authenticatedAt
            )
        } returns proven

        assertSame(proven, applier.apply(session, identity, observedRequest, declareKind))
    }

    @Test
    fun `apply - Refuse a provider identity linked to no account, proving and refreshing nothing`() = runTest {
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns reauthentication

        val exception = assertThrows<BusinessException> {
            applier.apply(session, identityLinkedTo(null), observedRequest, declareKind)
        }

        assertEquals("provider.not_linked", exception.detailsId)
        assertTrue(exception.recoverable)
        assertEquals("provider", exception.values["providerId"])
        coVerify(exactly = 0) { providerClaimsManager.refreshUserInfo(any(), any()) }
        coVerify(exactly = 0) { reauthenticationManager.markAccountProven(any(), any(), any(), any()) }
    }

    @Test
    fun `apply - Refuse a provider identity linked to another account, proving and refreshing nothing`() = runTest {
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns reauthentication

        val exception = assertThrows<BusinessException> {
            applier.apply(session, identityLinkedTo(UUID.randomUUID()), observedRequest, declareKind)
        }

        assertEquals("provider.not_linked", exception.detailsId)
        coVerify(exactly = 0) { providerClaimsManager.refreshUserInfo(any(), any()) }
        coVerify(exactly = 0) { reauthenticationManager.markAccountProven(any(), any(), any(), any()) }
    }
}
