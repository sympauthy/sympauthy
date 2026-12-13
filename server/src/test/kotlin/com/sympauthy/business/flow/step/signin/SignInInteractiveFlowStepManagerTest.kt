package com.sympauthy.business.flow.step.signin

import com.sympauthy.business.audit.AuditAuthFactor
import com.sympauthy.business.audit.AuditFailure
import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.InteractiveFlowCredentialDispatcher
import com.sympauthy.business.flow.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.InteractiveFlowHandlerRegistry
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowSignInRecorder
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.SIGN_IN_ANY_ACCOUNT
import com.sympauthy.business.flow.passkey.InteractiveFlowSessionPasskeyManager
import com.sympauthy.business.flow.passkey.PasskeyRequestOptions
import com.sympauthy.business.flow.step.reauthentication.InteractiveFlowSessionStepReauthentication
import com.sympauthy.business.flow.step.reauthentication.ReauthenticationCredentialApplier
import com.sympauthy.business.flow.step.reauthentication.ReauthenticationInteractiveFlowStepManager
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.mfa.Passkey
import com.sympauthy.business.mfa.PasskeyAssertion
import com.sympauthy.business.mfa.PasskeyManager
import com.sympauthy.business.password.PasswordManager
import com.sympauthy.business.provider.ProviderClaimsManager
import com.sympauthy.business.securitycontext.UserSecurityContextManager
import com.sympauthy.business.securitycontext.edge.observedRequestOf
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserManager
import com.sympauthy.business.user.UserStatus
import com.sympauthy.config.auth.AuthConfig
import com.sympauthy.platform.telemetry.AuthenticationMetrics
import com.sympauthy.platform.telemetry.AuthenticationMetrics.Companion.AUTHENTICATION_ATTEMPTS
import com.sympauthy.platform.telemetry.CustomSpanTracer
import com.sympauthy.platform.telemetry.InMemoryMetrics
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.spyk
import io.opentelemetry.api.OpenTelemetry
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.UUID

@ExtendWith(MockKExtension::class)
class SignInInteractiveFlowStepManagerTest {

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager

    @MockK
    lateinit var collectedClaimManager: CollectedClaimManager

    @MockK
    lateinit var passwordManager: PasswordManager

    @MockK
    lateinit var reauthenticationManager: ReauthenticationInteractiveFlowStepManager

    @MockK
    lateinit var providerClaimsManager: ProviderClaimsManager

    @MockK
    lateinit var providerEstablisher: InteractiveAuthFlowSessionProviderEstablisher

    @MockK(relaxed = true)
    lateinit var userSecurityContextManager: UserSecurityContextManager

    @MockK
    lateinit var userManager: UserManager

    @MockK
    lateinit var uncheckedAuthConfig: AuthConfig

    @MockK(relaxed = true)
    lateinit var signInRecorder: InteractiveFlowSignInRecorder

    @MockK
    lateinit var passkeyManager: PasskeyManager

    @MockK
    lateinit var sessionPasskeyManager: InteractiveFlowSessionPasskeyManager

    private val metrics = InMemoryMetrics()

    @SpyK
    var authenticationMetrics = AuthenticationMetrics(metrics.openTelemetry)

    lateinit var manager: SignInInteractiveFlowStepManager

    /**
     * The manager over the real dispatch and the components applying a credential, built on the doubles above, so
     * a sign-in is asserted by what it does to the session whichever step applies it.
     */
    @BeforeEach
    fun createManager() {
        val credentialDispatcher = InteractiveFlowCredentialDispatcher(
            handlerRegistry = InteractiveFlowHandlerRegistry(
                handlers = emptyList(),
                credentialAppliers = listOf(
                    ReauthenticationCredentialApplier(reauthenticationManager, providerClaimsManager, signInRecorder),
                    AccountEstablishingCredentialApplier(
                        sessionManager = sessionManager,
                        authorizationManager = authorizationManager,
                        userSecurityContextManager = userSecurityContextManager,
                        providerClaimsManager = providerClaimsManager,
                        establisher = providerEstablisher,
                        customSpanTracer = CustomSpanTracer(OpenTelemetry.noop())
                    )
                ),
                flowTypeHandlers = emptyList()
            ),
            providerClaimsManager = providerClaimsManager
        )
        manager = spyk(
            SignInInteractiveFlowStepManager(
                collectedClaimManager = collectedClaimManager,
                passwordManager = passwordManager,
                credentialDispatcher = credentialDispatcher,
                userManager = userManager,
                uncheckedAuthConfig = uncheckedAuthConfig,
                authenticationMetrics = authenticationMetrics,
                signInRecorder = signInRecorder,
                reauthenticationManager = reauthenticationManager,
                passkeyManager = passkeyManager,
                sessionPasskeyManager = sessionPasskeyManager
            )
        )
    }

    private val login = "user@example.com"
    private val password = "s3cret"
    private val sessionId = UUID.randomUUID()

    private val userId = UUID.randomUUID()

    /** The password [password] matches, which the authorization records as the one proven. */
    private val passwordId = UUID.randomUUID()

    private val user = User(
        id = userId,
        status = UserStatus.ENABLED,
        creationDate = LocalDateTime.now(),
        sessionId = null
    )

    /** Where a session stands while nobody is signed in to it and it establishes its account by signing in. */
    private val signingIn = InteractiveFlowCurrentStep(InteractiveFlowStep.SIGN_IN, SIGN_IN_ANY_ACCOUNT, mockk())

    /** Where a session whose account is fixed stands while its second factor is challenged. */
    private val challenging = InteractiveFlowCurrentStep(
        InteractiveFlowStep.MFA_CHALLENGE, InteractiveFlowStepPage.MfaSelectionForChallenge, mockk()
    )

    /**
     * A session holding no account and no re-authentication, establishing its account by [establishingStep] behind
     * [stepsInFront] and in front of the claims an authorization collects.
     */
    private fun acceptingAnyUser(
        establishingStep: InteractiveFlowStep = InteractiveFlowStep.SIGN_IN,
        stepsInFront: List<InteractiveFlowStep> = emptyList()
    ) = mockk<OnGoingInteractiveFlowSession> {
        every { this@mockk.userId } returns null
        every { steps } returns stepsInFront + listOf(
            establishingStep,
            InteractiveFlowStep.CLAIMS,
            InteractiveFlowStep.CLAIMS_VALIDATION
        )
        every { id } returns sessionId
    }

    /**
     * Put a re-authentication gate naming [accountId] in front of [session], and return where the session then
     * stands.
     */
    private fun reauthenticating(session: OnGoingInteractiveFlowSession, accountId: UUID): InteractiveFlowCurrentStep {
        val reauthentication = InteractiveFlowSessionStepReauthentication(sessionId = sessionId, userId = accountId)
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns reauthentication
        return InteractiveFlowCurrentStep(
            InteractiveFlowStep.REAUTHENTICATION,
            InteractiveFlowStepPage.SignIn(userId = accountId, signUpAllowed = false, passwordResetAllowed = false),
            session
        )
    }

    /** The record [reauthenticating] put on a session, naming [accountId]. */
    private fun reauthenticationOf(accountId: UUID) =
        InteractiveFlowSessionStepReauthentication(sessionId = sessionId, userId = accountId)

    /**
     * Stub the shared prelude of a successful credential check: sign-in enabled, the login resolves to [user]
     * and the password matches. The two reads are final, stubbed on the spy via mockk inline.
     */
    private fun stubSuccessfulCredential() {
        every { manager.signInEnabled } returns true
        coEvery { manager.findByAnyIdentifierClaimValue(login) } returns user
        coEvery { passwordManager.findMatchingPasswordIdOrNull(user, password) } returns passwordId
    }

    /** Stub signing [session] in as [user], and return the session as it then stands. */
    private fun stubSignedIn(session: OnGoingInteractiveFlowSession): OnGoingInteractiveFlowSession {
        val updated = mockk<OnGoingInteractiveFlowSession>()
        coEvery { sessionManager.setAuthenticatedUserId(session, userId, any()) } returns updated
        coEvery { authorizationManager.setAuthenticationDate(updated, passwordId) } returns Unit
        return updated
    }

    @Test
    fun `findByAnyIdentifierClaimValue - Hands the value folded per claim to the account read`() = runTest {
        // Which fold each claim gets is CollectedClaimManagerTest's, and which row answers is
        // UserManagerTest's; what this holds is that the one is what reaches the other.
        val folded = mapOf("email" to login)
        every { collectedClaimManager.getIdentifierFoldedValuesOf(login) } returns folded
        coEvery { userManager.findByAnyIdentifierClaimValue(folded) } returns user

        assertSame(user, manager.findByAnyIdentifierClaimValue(login))
    }

    @Test
    fun `findByAnyIdentifierClaimValue - Answers none where no committed claim holds the value`() = runTest {
        every { collectedClaimManager.getIdentifierFoldedValuesOf(login) } returns mapOf("email" to login)
        coEvery { userManager.findByAnyIdentifierClaimValue(any()) } returns null

        assertNull(manager.findByAnyIdentifierClaimValue(login))
    }

    @Test
    fun `signInWithPassword - Re-authentication proves the account the gate names`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val observedRequest = observedRequestOf()
        stubSuccessfulCredential()
        val current = reauthenticating(session, userId)
        val reauthentication = reauthenticationOf(userId)
        coEvery {
            reauthenticationManager.markAccountProven(session, reauthentication, passwordId, observedRequest)
        } returns session

        val result = manager.signInWithPassword(session, current, login, password, observedRequest)

        assertSame(session, result)
        coVerify { reauthenticationManager.markAccountProven(session, reauthentication, passwordId, observedRequest) }
        coVerify(exactly = 0) { sessionManager.setAuthenticatedUserId(any(), any(), any()) }
    }

    @Test
    @Suppress("MaxLineLength")
    fun `signInWithPassword - Re-authentication in front of a sign-in answers the session the proof signed in`() = runTest {
        // A gate put in front of an authorization runs while nobody is signed in: the proof, and nothing
        // here, is what signs the named account in.
        val session = mockk<OnGoingInteractiveFlowSession> { every { this@mockk.userId } returns null }
        val signedIn = mockk<OnGoingInteractiveFlowSession>()
        val observedRequest = observedRequestOf()
        stubSuccessfulCredential()
        val current = reauthenticating(session, userId)
        coEvery {
            reauthenticationManager.markAccountProven(session, reauthenticationOf(userId), passwordId, observedRequest)
        } returns signedIn

        val result = manager.signInWithPassword(session, current, login, password, observedRequest)

        assertSame(signedIn, result)
        coVerify(exactly = 0) { sessionManager.setAuthenticatedUserId(any(), any(), any()) }
        coVerify(exactly = 0) { authorizationManager.setAuthenticationDate(any(), any()) }
    }

    @Test
    fun `signInWithPassword - Re-authentication rejects a different account and never switches identity`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { this@mockk.userId } returns UUID.randomUUID() // a different, already-fixed user
        }
        stubSuccessfulCredential()
        val current = reauthenticating(session, UUID.randomUUID())

        val exception = assertThrows<BusinessException> {
            manager.signInWithPassword(session, current, login, password, observedRequestOf())
        }

        assertEquals("flow.reauthentication.wrong_account", exception.detailsId)
        assertTrue(exception.recoverable)
        coVerify(exactly = 0) { reauthenticationManager.markAccountProven(any(), any(), any(), any()) }
        coVerify(exactly = 0) { sessionManager.setAuthenticatedUserId(any(), any(), any()) }
    }

    @Test
    @Suppress("MaxLineLength")
    fun `signInWithPassword - Re-authentication in front of a sign-in rejects another account and establishes none`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> { every { this@mockk.userId } returns null }
        stubSuccessfulCredential()
        val current = reauthenticating(session, UUID.randomUUID())

        val exception = assertThrows<BusinessException> {
            manager.signInWithPassword(session, current, login, password, observedRequestOf())
        }

        // Not the plain sign-in it would be without the gate: the credential's own account is not signed in.
        assertEquals("flow.reauthentication.wrong_account", exception.detailsId)
        coVerify(exactly = 0) { sessionManager.setAuthenticatedUserId(any(), any(), any()) }
        coVerify(exactly = 0) { userSecurityContextManager.markProven(any(), any()) }
    }

    @Test
    @Suppress("MaxLineLength")
    fun `signInWithPassword - Does not establish or switch identity when a later step is active after re-auth`() = runTest {
        // Regression for the confirm-never-establish gap: once REAUTHENTICATION has resolved and a later
        // step (e.g. MFA_CHALLENGE) is active, a re-submitted sign-in POST must NOT fall through to the
        // establish path and switch the already-fixed session user.
        val session = mockk<OnGoingInteractiveFlowSession>()
        every { session.userId } returns UUID.randomUUID() // already fixed
        stubSuccessfulCredential()

        val result = manager.signInWithPassword(session, challenging, login, password, observedRequestOf())

        assertSame(session, result)
        coVerify(exactly = 0) { sessionManager.setAuthenticatedUserId(any(), any(), any()) }
        coVerify(exactly = 0) { reauthenticationManager.markAccountProven(any(), any(), any(), any()) }
        assertTrue(
            metrics.pointsOrEmpty(AUTHENTICATION_ATTEMPTS).isEmpty(), "a step that no longer signs in is no attempt"
        )
    }

    @Test
    fun `signInWithPassword - Normal sign-in establishes identity and skips the re-authentication branch`() = runTest {
        val session = acceptingAnyUser()
        stubSuccessfulCredential()
        val updated = stubSignedIn(session)

        val result = manager.signInWithPassword(session, signingIn, login, password, observedRequestOf())

        assertSame(updated, result)
        coVerify { sessionManager.setAuthenticatedUserId(session, userId, any()) }
        coVerify { authorizationManager.setAuthenticationDate(updated, passwordId) }
        coVerify(exactly = 0) { reauthenticationManager.markAccountProven(any(), any(), any(), any()) }
    }

    @Test
    fun `signInWithPassword - Signs in a session establishing its account by signing up`() = runTest {
        val session = acceptingAnyUser(establishingStep = InteractiveFlowStep.SIGN_UP)
        stubSuccessfulCredential()
        val updated = stubSignedIn(session)

        val result = manager.signInWithPassword(
            session,
            InteractiveFlowCurrentStep(InteractiveFlowStep.SIGN_UP, InteractiveFlowStepPage.SignUp, session),
            login,
            password,
            observedRequestOf()
        )

        assertSame(updated, result)
        coVerify { authorizationManager.setAuthenticationDate(updated, passwordId) }
    }

    @Test
    fun `signInWithPassword - Signs in while a password reset stands in front of the sign-in`() = runTest {
        val session = acceptingAnyUser(
            stepsInFront = listOf(
                InteractiveFlowStep.PASSWORD_RESET,
                InteractiveFlowStep.PASSWORD_RESET_VALIDATION,
                InteractiveFlowStep.PASSWORD_RESET_CHOICE
            )
        )
        stubSuccessfulCredential()
        val updated = stubSignedIn(session)

        val result = manager.signInWithPassword(
            session,
            InteractiveFlowCurrentStep(
                InteractiveFlowStep.PASSWORD_RESET_VALIDATION, InteractiveFlowStepPage.ResetPasswordValidate, session
            ),
            login,
            password,
            observedRequestOf()
        )

        assertSame(updated, result)
    }

    /**
     * The password is verified against whatever account matches the login, which is not necessarily this
     * session's. Anybody holding the session's state — which carries no identity and travels in a URL —
     * can post their own valid credentials into a flow already fixed to somebody else, and the place they
     * did it from must not be recorded as that person's.
     */
    @Test
    fun `signInWithPassword - Records nothing where the credential resolved no user for this session`() = runTest {
        // The session is left unable to answer for its id on purpose: observing reads it, so a call that
        // reached the observation would fail here rather than quietly record the wrong person's address.
        val session = mockk<OnGoingInteractiveFlowSession>()
        every { session.userId } returns UUID.randomUUID()
        stubSuccessfulCredential()

        manager.signInWithPassword(session, challenging, login, password, observedRequestOf())

        coVerify(exactly = 0) { userSecurityContextManager.markProven(any(), any()) }
    }

    @Test
    fun `signInWithPassword - Records nothing where the password did not verify`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        every { manager.signInEnabled } returns true
        coEvery { manager.findByAnyIdentifierClaimValue(login) } returns user
        coEvery { passwordManager.findMatchingPasswordIdOrNull(user, password) } returns null

        assertThrows<BusinessException> {
            manager.signInWithPassword(session, signingIn, login, password, observedRequestOf())
        }

        coVerify(exactly = 0) { userSecurityContextManager.markProven(any(), any()) }
    }

    @Test
    fun `signInWithPassword - Record a wrong password as a failed sign-in against the account, named as typed`() =
        runTest {
            val session = mockk<OnGoingInteractiveFlowSession>()
            every { manager.signInEnabled } returns true
            coEvery { manager.findByAnyIdentifierClaimValue(login) } returns user
            coEvery { passwordManager.findMatchingPasswordIdOrNull(user, password) } returns null

            assertThrows<BusinessException> {
                manager.signInWithPassword(session, signingIn, login, password, observedRequestOf())
            }

            coVerify { signInRecorder.recordFailedSignIn(session, userId, AuditFailure.INVALID_CREDENTIALS, login) }
        }

    @Test
    fun `signInWithPassword - Record a sign-in into a disabled account as refused for it`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        every { manager.signInEnabled } returns true
        coEvery { manager.findByAnyIdentifierClaimValue(login) } returns user.copy(status = UserStatus.DISABLED)

        assertThrows<BusinessException> {
            manager.signInWithPassword(session, signingIn, login, password, observedRequestOf())
        }

        coVerify { signInRecorder.recordFailedSignIn(session, userId, AuditFailure.ACCOUNT_DISABLED, login) }
        coVerify(exactly = 0) { passwordManager.findMatchingPasswordIdOrNull(any(), any()) }
    }

    @Test
    fun `signInWithPassword - Record a wrong password at a re-authentication against the account it names`() =
        runTest {
            val session = mockk<OnGoingInteractiveFlowSession>()
            val reauthenticatedId = UUID.randomUUID()
            val current = reauthenticating(session, reauthenticatedId)
            every { manager.signInEnabled } returns true
            coEvery { manager.findByAnyIdentifierClaimValue(login) } returns user
            coEvery { passwordManager.findMatchingPasswordIdOrNull(user, password) } returns null

            assertThrows<BusinessException> {
                manager.signInWithPassword(session, current, login, password, observedRequestOf())
            }

            coVerify { signInRecorder.recordFailedSignIn(session, reauthenticatedId, AuditFailure.INVALID_CREDENTIALS) }
            coVerify(exactly = 0) { signInRecorder.recordFailedSignIn(any(), userId, any(), any()) }
        }

    @Test
    fun `signInWithPassword - Record a wrong password of the re-authenticated account, named as typed`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val current = reauthenticating(session, userId)
        every { manager.signInEnabled } returns true
        coEvery { manager.findByAnyIdentifierClaimValue(login) } returns user
        coEvery { passwordManager.findMatchingPasswordIdOrNull(user, password) } returns null

        assertThrows<BusinessException> {
            manager.signInWithPassword(session, current, login, password, observedRequestOf())
        }

        coVerify { signInRecorder.recordFailedSignIn(session, userId, AuditFailure.INVALID_CREDENTIALS, login) }
    }

    @Test
    fun `signInWithPassword - Record no failed sign-in for a login no account holds`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        every { manager.signInEnabled } returns true
        coEvery { manager.findByAnyIdentifierClaimValue(login) } returns null

        assertThrows<BusinessException> {
            manager.signInWithPassword(session, signingIn, login, password, observedRequestOf())
        }

        coVerify(exactly = 0) { signInRecorder.recordFailedSignIn(any(), any(), any(), any()) }
    }

    @Test
    fun `signInWithPassword - Records nothing where re-authentication named a different account`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { this@mockk.userId } returns UUID.randomUUID()
        }
        stubSuccessfulCredential()
        val current = reauthenticating(session, UUID.randomUUID())

        assertThrows<BusinessException> {
            manager.signInWithPassword(session, current, login, password, observedRequestOf())
        }

        coVerify(exactly = 0) { userSecurityContextManager.markProven(any(), any()) }
    }

    @Test
    fun `signInWithPassword - Records where a normal sign-in established identity`() = runTest {
        val session = acceptingAnyUser()
        stubSuccessfulCredential()
        stubSignedIn(session)

        manager.signInWithPassword(session, signingIn, login, password, observedRequestOf())

        coVerify { userSecurityContextManager.markProven(sessionId, any()) }
    }

    @Test
    fun `signInWithPassword - Hands the place to the proof where re-authentication matched`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val observedRequest = observedRequestOf()
        stubSuccessfulCredential()
        val current = reauthenticating(session, userId)
        val reauthentication = reauthenticationOf(userId)
        coEvery {
            reauthenticationManager.markAccountProven(session, reauthentication, passwordId, observedRequest)
        } returns session

        manager.signInWithPassword(session, current, login, password, observedRequest)

        // The proof records the place and, where it signs the account in, the authentication date; this
        // records neither itself, so neither is written twice.
        coVerify { reauthenticationManager.markAccountProven(session, reauthentication, passwordId, observedRequest) }
        coVerify(exactly = 0) { userSecurityContextManager.markProven(any(), any()) }
        coVerify(exactly = 0) { authorizationManager.setAuthenticationDate(any(), any()) }
    }

    private val passkey = Passkey(
        id = UUID.randomUUID(),
        userId = userId,
        credentialId = byteArrayOf(1, 2, 3),
        attestedCredentialData = ByteArray(64),
        attachment = null,
        creationDate = LocalDateTime.now()
    )

    private val assertion = PasskeyAssertion(
        credentialId = passkey.credentialId,
        clientDataJson = ByteArray(8),
        authenticatorData = ByteArray(37),
        signature = ByteArray(64),
        userHandle = null
    )

    /** Passkeys are enabled, and the passkey [assertion] names is held for [holder]. */
    private fun stubPasskeyHeld(holder: User? = user) {
        every { sessionPasskeyManager.checkEnabled() } returns Unit
        coEvery { passkeyManager.findByCredentialIdOrNull(passkey.credentialId) } returns passkey
        coEvery { userManager.findByIdOrNull(userId) } returns holder
    }

    @Test
    fun `signInWithPasskey - Signs the account in and passes its second factor`() = runTest {
        val session = acceptingAnyUser()
        stubPasskeyHeld()
        coEvery { sessionPasskeyManager.verifyAssertion(session, passkey, assertion) } returns true
        val signedIn = mockk<OnGoingInteractiveFlowSession>()
        val passed = mockk<OnGoingInteractiveFlowSession>()
        coEvery { sessionManager.setAuthenticatedUserId(session, userId, any()) } returns signedIn
        coEvery { authorizationManager.setAuthenticationDate(signedIn, null, passkey.id) } returns Unit
        coEvery { sessionManager.setMfaPassed(signedIn) } returns passed

        val result = manager.signInWithPasskey(session, signingIn, assertion, observedRequestOf())

        assertSame(passed, result)
        coVerifyOrder {
            userSecurityContextManager.markProven(sessionId, any())
            sessionManager.setAuthenticatedUserId(session, userId, any())
            authorizationManager.setAuthenticationDate(signedIn, null, passkey.id)
            sessionManager.setMfaPassed(signedIn)
        }
    }

    @Test
    fun `getPasskeyRequestOptionsOrNull - Offers any passkey the browser holds where the pages said nothing`() =
        runTest {
            val session = mockk<OnGoingInteractiveFlowSession> { every { passkeyUsable } returns null }
            val options = mockk<PasskeyRequestOptions>()
            every { sessionPasskeyManager.enabled } returns true
            coEvery { sessionPasskeyManager.getRequestOptions(session, null) } returns options

            assertSame(options, manager.getPasskeyRequestOptionsOrNull(session, null))
        }

    @Test
    fun `getPasskeyRequestOptionsOrNull - Offers none where the pages said their browser cannot use a passkey`() =
        runTest {
            val session = mockk<OnGoingInteractiveFlowSession> { every { passkeyUsable } returns false }
            every { sessionPasskeyManager.enabled } returns true

            assertNull(manager.getPasskeyRequestOptionsOrNull(session, null))
            coVerify(exactly = 0) { sessionPasskeyManager.getRequestOptions(any(), any()) }
        }

    @Test
    fun `signInWithPasskey - Refuses while passkeys are disabled, before reading any passkey`() = runTest {
        val session = acceptingAnyUser()
        every { sessionPasskeyManager.checkEnabled() } throws
            recoverableBusinessExceptionOf("flow.passkey.disabled", "description.flow.passkey.disabled")

        val exception = assertThrows<BusinessException> {
            manager.signInWithPasskey(session, signingIn, assertion, observedRequestOf())
        }

        assertEquals("flow.passkey.disabled", exception.detailsId)
        coVerify(exactly = 0) { passkeyManager.findByCredentialIdOrNull(any()) }
        coVerify(exactly = 0) { signInRecorder.recordFailedSignIn(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `signInWithPasskey - Refuses a passkey the server does not hold and records nothing`() = runTest {
        val session = acceptingAnyUser()
        every { sessionPasskeyManager.checkEnabled() } returns Unit
        coEvery { passkeyManager.findByCredentialIdOrNull(passkey.credentialId) } returns null

        val exception = assertThrows<BusinessException> {
            manager.signInWithPasskey(session, signingIn, assertion, observedRequestOf())
        }

        assertEquals("flow.passkey.sign_in.invalid", exception.detailsId)
        assertTrue(exception.recoverable)
        coVerify(exactly = 0) { signInRecorder.recordFailedSignIn(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `signInWithPasskey - Records a signature that does not verify against the account of the passkey`() = runTest {
        val session = acceptingAnyUser()
        stubPasskeyHeld()
        coEvery { sessionPasskeyManager.verifyAssertion(session, passkey, assertion) } returns false

        val exception = assertThrows<BusinessException> {
            manager.signInWithPasskey(session, signingIn, assertion, observedRequestOf())
        }

        assertEquals("flow.passkey.sign_in.invalid", exception.detailsId)
        coVerify {
            signInRecorder.recordFailedSignIn(
                session, userId, AuditFailure.INVALID_CREDENTIALS, null, AuditAuthFactor.WEBAUTHN
            )
        }
        coVerify(exactly = 0) { sessionManager.setAuthenticatedUserId(any(), any(), any()) }
    }

    @Test
    fun `signInWithPasskey - Refuses the passkey of an account not enabled before checking its signature`() = runTest {
        val session = acceptingAnyUser()
        stubPasskeyHeld(user.copy(status = UserStatus.DISABLED))

        val exception = assertThrows<BusinessException> {
            manager.signInWithPasskey(session, signingIn, assertion, observedRequestOf())
        }

        assertEquals("flow.passkey.sign_in.invalid", exception.detailsId)
        coVerify {
            signInRecorder.recordFailedSignIn(
                session, userId, AuditFailure.ACCOUNT_DISABLED, null, AuditAuthFactor.WEBAUTHN
            )
        }
        coVerify(exactly = 0) { sessionPasskeyManager.verifyAssertion(any(), any(), any()) }
    }

    @Test
    fun `signInWithPasskey - Re-authentication proves the account the gate names, passkey included`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val observedRequest = observedRequestOf()
        stubPasskeyHeld()
        coEvery { sessionPasskeyManager.verifyAssertion(session, passkey, assertion) } returns true
        val current = reauthenticating(session, userId)
        coEvery {
            reauthenticationManager.markAccountProven(
                session, reauthenticationOf(userId), null, observedRequest, passkey.id
            )
        } returns session

        assertSame(session, manager.signInWithPasskey(session, current, assertion, observedRequest))
    }

    @Test
    fun `signInWithPasskey - Re-authentication refuses the verified passkey of another account and records nothing`() =
        runTest {
            val session = mockk<OnGoingInteractiveFlowSession> { every { this@mockk.userId } returns null }
            stubPasskeyHeld()
            coEvery { sessionPasskeyManager.verifyAssertion(session, passkey, assertion) } returns true
            val current = reauthenticating(session, UUID.randomUUID())

            val exception = assertThrows<BusinessException> {
                manager.signInWithPasskey(session, current, assertion, observedRequestOf())
            }

            assertEquals("flow.reauthentication.wrong_account", exception.detailsId)
            coVerify(exactly = 0) { signInRecorder.recordFailedSignIn(any(), any(), any(), any(), any()) }
            coVerify(exactly = 0) { sessionManager.setAuthenticatedUserId(any(), any(), any()) }
        }

    @Test
    fun `signInWithPasskey - Re-authentication records against the gate a passkey of another account not verified`() =
        runTest {
            val session = mockk<OnGoingInteractiveFlowSession>()
            stubPasskeyHeld()
            coEvery { sessionPasskeyManager.verifyAssertion(session, passkey, assertion) } returns false
            val namedId = UUID.randomUUID()
            val current = reauthenticating(session, namedId)

            val exception = assertThrows<BusinessException> {
                manager.signInWithPasskey(session, current, assertion, observedRequestOf())
            }

            assertEquals("flow.passkey.sign_in.invalid", exception.detailsId)
            coVerify {
                signInRecorder.recordFailedSignIn(
                    session, namedId, AuditFailure.INVALID_CREDENTIALS, null, AuditAuthFactor.WEBAUTHN
                )
            }
        }
}
