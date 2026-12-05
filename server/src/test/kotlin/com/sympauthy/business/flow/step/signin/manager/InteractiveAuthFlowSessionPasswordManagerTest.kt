package com.sympauthy.business.flow.step.signin.manager

import com.sympauthy.business.flow.type.oauth2authorize.manager.InteractiveAuthFlowSessionManager
import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.claim.manager.CollectedClaimManager
import com.sympauthy.business.claim.model.CollectedClaimUpdate
import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.manager.InteractiveFlowCredentialDispatcher
import com.sympauthy.business.flow.manager.InteractiveFlowHandlerRegistry
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.type.oauth2authorize.model.InteractiveFlowSessionOAuth2
import com.sympauthy.business.flow.step.reauthentication.model.InteractiveFlowSessionReauthentication
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.SIGN_IN_ANY_ACCOUNT
import com.sympauthy.business.flow.type.oauth2authorize.manager.InteractiveFlowSessionOAuth2Manager
import com.sympauthy.business.flow.step.reauthentication.manager.InteractiveFlowSessionReauthenticationManager
import com.sympauthy.business.flow.step.reauthentication.manager.ReauthenticationCredentialApplier
import com.sympauthy.business.invitation.manager.InvitationManager
import com.sympauthy.business.invitation.model.LockedClaim
import com.sympauthy.business.password.manager.PasswordManager
import com.sympauthy.business.password.model.HashedPassword
import com.sympauthy.business.provider.manager.ProviderClaimsManager
import com.sympauthy.business.securitycontext.edge.model.observedRequestOf
import com.sympauthy.business.securitycontext.manager.UserSecurityContextManager
import com.sympauthy.business.user.manager.TakenIdentifier
import com.sympauthy.business.user.manager.UserManager
import com.sympauthy.business.user.mapper.UserMapper
import com.sympauthy.business.user.model.User
import com.sympauthy.business.user.model.UserStatus
import com.sympauthy.config.model.AuthConfig
import com.sympauthy.data.repository.CollectedClaimRepository
import com.sympauthy.data.repository.UserRepository
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics.Companion.AUTHENTICATION_ATTEMPTS
import com.sympauthy.platform.monitoring.telemetry.manager.CustomSpanTracer
import com.sympauthy.platform.monitoring.telemetry.manager.InMemoryMetrics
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
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class InteractiveAuthFlowSessionPasswordManagerTest {

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var oauth2Manager: InteractiveFlowSessionOAuth2Manager

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var collectedClaimManager: CollectedClaimManager

    @MockK
    lateinit var collectedClaimRepository: CollectedClaimRepository

    @MockK
    lateinit var invitationManager: InvitationManager

    @MockK
    lateinit var passwordManager: PasswordManager

    @MockK
    lateinit var interactiveAuthFlowSessionManager: InteractiveAuthFlowSessionManager

    @MockK
    lateinit var reauthenticationManager: InteractiveFlowSessionReauthenticationManager

    @MockK
    lateinit var providerClaimsManager: ProviderClaimsManager

    @MockK
    lateinit var providerEstablisher: InteractiveAuthFlowSessionProviderEstablisher

    @MockK(relaxed = true)
    lateinit var userSecurityContextManager: UserSecurityContextManager

    @MockK
    lateinit var userManager: UserManager

    @MockK
    lateinit var userRepository: UserRepository

    @MockK
    lateinit var userMapper: UserMapper

    @MockK
    lateinit var uncheckedAuthConfig: AuthConfig

    private val metrics = InMemoryMetrics()

    @SpyK
    var authenticationMetrics = AuthenticationMetrics(metrics.openTelemetry)

    lateinit var manager: InteractiveAuthFlowSessionPasswordManager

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
                    ReauthenticationCredentialApplier(reauthenticationManager, providerClaimsManager),
                    OAuth2AuthorizeCredentialApplier(
                        sessionManager = sessionManager,
                        oauth2Manager = oauth2Manager,
                        userSecurityContextManager = userSecurityContextManager,
                        providerClaimsManager = providerClaimsManager,
                        establisher = providerEstablisher,
                        customSpanTracer = CustomSpanTracer(OpenTelemetry.noop())
                    )
                )
            ),
            providerClaimsManager = providerClaimsManager
        )
        manager = spyk(
            InteractiveAuthFlowSessionPasswordManager(
                sessionManager = sessionManager,
                oauth2Manager = oauth2Manager,
                userSecurityContextManager = userSecurityContextManager,
                claimManager = claimManager,
                collectedClaimManager = collectedClaimManager,
                invitationManager = invitationManager,
                passwordManager = passwordManager,
                interactiveAuthFlowSessionManager = interactiveAuthFlowSessionManager,
                credentialDispatcher = credentialDispatcher,
                userManager = userManager,
                uncheckedAuthConfig = uncheckedAuthConfig,
                authenticationMetrics = authenticationMetrics
            )
        )
    }

    private val login = "user@example.com"
    private val password = "s3cret"
    private val sessionId = UUID.randomUUID()
    /** The account a refusal names as holding the value, which reaches an operator and never the person refused. */
    private val ownerId = UUID.randomUUID()

    private val userId = UUID.randomUUID()

    /** The password [password] matches, which the authorization records as the one proven. */
    private val passwordId = UUID.randomUUID()

    private val user = User(
        id = userId,
        status = UserStatus.ENABLED,
        creationDate = LocalDateTime.now(),
        sessionId = null
    )

    /** Where a session the authorization drives stands while nobody is signed in to it. */
    private val signingIn =
        InteractiveFlowCurrentStep(InteractiveFlowStep.OAUTH2_AUTHORIZE, SIGN_IN_ANY_ACCOUNT)

    /** Where a session whose account is fixed stands while its second factor is challenged. */
    private val challenging = InteractiveFlowCurrentStep(
        InteractiveFlowStep.MFA_CHALLENGE, InteractiveFlowStepPage.MfaSelectionForChallenge
    )

    /**
     * Put a re-authentication gate naming [accountId] in front of [session], and return where the session then
     * stands.
     */
    private fun reauthenticating(session: OnGoingInteractiveFlowSession, accountId: UUID): InteractiveFlowCurrentStep {
        val reauthentication = InteractiveFlowSessionReauthentication(sessionId = sessionId, userId = accountId)
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns reauthentication
        return InteractiveFlowCurrentStep(
            InteractiveFlowStep.REAUTHENTICATION,
            InteractiveFlowStepPage.SignIn(userId = accountId, signUpAllowed = false, passwordResetAllowed = false)
        )
    }

    /** The record [reauthenticating] put on a session, naming [accountId]. */
    private fun reauthenticationOf(accountId: UUID) =
        InteractiveFlowSessionReauthentication(sessionId = sessionId, userId = accountId)

    /**
     * Stub the shared prelude of a successful credential check: sign-in enabled, the login resolves to [user]
     * and the password matches. The two reads are final, stubbed on the spy via mockk inline.
     */
    private fun stubSuccessfulCredential() {
        every { manager.signInEnabled } returns true
        coEvery { manager.findByAnyIdentifierClaimValue(login) } returns user
        coEvery { passwordManager.findMatchingPasswordIdOrNull(user, password) } returns passwordId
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
        coVerify(exactly = 0) { oauth2Manager.setAuthenticationDate(any(), any()) }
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
    fun `signUpWithClaimsAndPassword - Counts no attempt for a session already signed up`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> { every { userId } returns UUID.randomUUID() }

        val result = manager.signUpWithClaimsAndPassword(session, emptyList(), password, observedRequestOf())

        assertSame(session, result)
        assertTrue(metrics.pointsOrEmpty(AUTHENTICATION_ATTEMPTS).isEmpty(), "a retried sign-up creates nothing")
    }

    @Test
    fun `signUpWithClaimsAndPassword - Creates nothing while a re-authentication names the account`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { userId } returns null
            every { steps } returns listOf(
                InteractiveFlowStep.REAUTHENTICATION,
                InteractiveFlowStep.LINK_PROVIDER,
                InteractiveFlowStep.OAUTH2_AUTHORIZE
            )
        }

        val result = manager.signUpWithClaimsAndPassword(session, emptyList(), password, observedRequestOf())

        assertSame(session, result)
        coVerify(exactly = 0) { userManager.createUser(any()) }
    }

    @Test
    fun `signUpWithClaimsAndPassword - Refuses while password sign-up is disabled, before creating the account`() =
        runTest {
            val session = mockk<OnGoingInteractiveFlowSession> {
                every { userId } returns null
                every { steps } returns listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE)
            }
            every { manager.signUpEnabled } returns false

            val exception = assertThrows<BusinessException> {
                manager.signUpWithClaimsAndPassword(
                    session = session,
                    unfilteredUpdates = listOf(claimUpdate("email", login)),
                    password = password,
                    observedRequest = observedRequestOf()
                )
            }

            assertEquals("flow.password.sign_up.disabled", exception.detailsId)
            assertFalse(exception.recoverable)
            coVerify(exactly = 0) { oauth2Manager.fetchOAuth2(any()) }
            coVerify(exactly = 0) { userManager.createUser(any()) }
            coVerify(exactly = 0) { passwordManager.createPassword(any(), any()) }
        }

    @Test
    fun `signInWithPassword - Normal sign-in establishes identity and skips the re-authentication branch`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { this@mockk.userId } returns null
            every { steps } returns listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE)
            every { id } returns sessionId
        }
        val updated = mockk<OnGoingInteractiveFlowSession>()
        stubSuccessfulCredential()
        coEvery { oauth2Manager.setAuthenticationDate(updated, passwordId) } returns Unit
        coEvery { sessionManager.setAuthenticatedUserId(session, userId, any()) } returns updated

        val result = manager.signInWithPassword(session, signingIn, login, password, observedRequestOf())

        assertSame(updated, result)
        coVerify { sessionManager.setAuthenticatedUserId(session, userId, any()) }
        coVerify { oauth2Manager.setAuthenticationDate(updated, passwordId) }
        coVerify(exactly = 0) { reauthenticationManager.markAccountProven(any(), any(), any(), any()) }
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
    fun `checkForConflictingUsers - Refuses recoverably when a committed account holds one value`() = runTest {
        val updates = listOf(claimUpdate("email", "a@example.com"), claimUpdate("phone_number", "+33612345678"))
        val offered = mapOf("email" to "\"a@example.com\"", "phone_number" to "\"+33612345678\"")
        every { collectedClaimManager.getIdentifierFoldedValuesIn(updates) } returns offered
        coEvery {
            userManager.findTakenIdentifierOrNull(null, listOf("email", "phone_number"), emptyMap())
        } returns null
        coEvery {
            userManager.findTakenIdentifierOrNull(null, listOf("email", "phone_number"), offered)
        } returns TakenIdentifier(claimId = "email", userId = ownerId)

        val exception = assertThrows<BusinessException> { manager.checkForConflictingUsers(updates) }

        assertEquals("flow.password.sign_up.existing", exception.detailsId)
        assertTrue(exception.recoverable)
        assertEquals("email", exception.values["claim"])
        assertEquals(ownerId.toString(), exception.values["userId"])
    }

    @Test
    fun `checkForConflictingUsers - Names no account, since the one being signed up does not exist yet`() =
        runTest {
            val updates = listOf(claimUpdate("email", "a@example.com"))
            val offered = mapOf("email" to "\"a@example.com\"")
            every { collectedClaimManager.getIdentifierFoldedValuesIn(updates) } returns offered
            coEvery { userManager.findTakenIdentifierOrNull(null, any(), any()) } returns null

            manager.checkForConflictingUsers(updates)

            coVerify { userManager.findTakenIdentifierOrNull(null, listOf("email"), offered) }
        }

    @Test
    fun `checkForConflictingUsers - Searches a claim the offered values are silent about`() = runTest {
        val updates = listOf(claimUpdate("email", "a@example.com"), CollectedClaimUpdate(claimOf("name"), null))
        // An update clearing a claim carries no value — which claims carry one is
        // CollectedClaimManagerTest's — and the claim is searched all the same, because a value has to be
        // free across every one of them.
        val offered = mapOf("email" to "\"a@example.com\"")
        every { collectedClaimManager.getIdentifierFoldedValuesIn(updates) } returns offered
        coEvery { userManager.findTakenIdentifierOrNull(null, any(), any()) } returns null

        manager.checkForConflictingUsers(updates)

        coVerify { userManager.findTakenIdentifierOrNull(null, listOf("email", "name"), offered) }
    }

    @Test
    fun `checkForMissingClaims - Refuses recoverably a claim no update was submitted for`() {
        val email = claimOf("email")

        val exception = assertThrows<BusinessException> { manager.checkForMissingClaims(mapOf(email to null)) }

        assertEquals("flow.password.sign_up.missing_claim", exception.detailsId)
        assertTrue(exception.recoverable)
        assertEquals("email", exception.values["claim"])
    }

    @Test
    fun `checkForMissingClaims - Refuses recoverably a claim whose update carries no value`() {
        val email = claimOf("email")
        val cleared = CollectedClaimUpdate(claim = email, value = Optional.empty())

        val exception = assertThrows<BusinessException> { manager.checkForMissingClaims(mapOf(email to cleared)) }

        assertEquals("flow.password.sign_up.missing_claim", exception.detailsId)
        assertTrue(exception.recoverable)
        assertEquals("email", exception.values["claim"])
    }

    @Test
    fun `checkForMissingClaims - Names the claim missing a value rather than one carrying it`() {
        val email = mockk<EnabledClaim>()
        val username = claimOf("preferred_username")

        val exception = assertThrows<BusinessException> {
            manager.checkForMissingClaims(
                mapOf(
                    email to CollectedClaimUpdate(email, Optional.of("a@example.com")),
                    username to CollectedClaimUpdate(username, Optional.empty())
                )
            )
        }

        assertEquals("preferred_username", exception.values["claim"])
    }

    @Test
    fun `checkForMissingClaims - Accepts every claim carrying a value`() {
        val email = mockk<EnabledClaim>()
        val username = mockk<EnabledClaim>()

        assertDoesNotThrow {
            manager.checkForMissingClaims(
                mapOf(
                    email to CollectedClaimUpdate(email, Optional.of("a@example.com")),
                    username to CollectedClaimUpdate(username, Optional.of("ada.lovelace"))
                )
            )
        }
    }

    @Test
    fun `createAccountWithClaimsAndPassword - Refuses a claim with no value before creating the account`() =
        runTest {
            val session = mockk<OnGoingInteractiveFlowSession>()
            val email = claimOf("email")
            val oauth2 = mockk<InteractiveFlowSessionOAuth2>()
            coEvery { oauth2Manager.fetchOAuth2(session) } returns oauth2
            coEvery { interactiveAuthFlowSessionManager.checkSignUpAllowed(oauth2, true) } returns Unit
            every { claimManager.listIdentifierClaims() } returns listOf(email)
            coEvery { interactiveAuthFlowSessionManager.listLockedClaims(session, listOf(email)) } returns emptyList()

            val exception = assertThrows<BusinessException> {
                manager.createAccountWithClaimsAndPassword(
                    session = session,
                    unfilteredUpdates = listOf(CollectedClaimUpdate(email, Optional.empty())),
                    password = password
                )
            }

            assertEquals("flow.password.sign_up.missing_claim", exception.detailsId)
            coVerify(exactly = 0) { userManager.createUser(any()) }
        }

    @Test
    fun `createAccountWithClaimsAndPassword - Refuses a blank password under the sign-up code first`() =
        runTest {
            val session = mockk<OnGoingInteractiveFlowSession>()
            val email = claimOf("email")
            val oauth2 = mockk<InteractiveFlowSessionOAuth2>()
            coEvery { oauth2Manager.fetchOAuth2(session) } returns oauth2
            coEvery { interactiveAuthFlowSessionManager.checkSignUpAllowed(oauth2, true) } returns Unit
            every { claimManager.listIdentifierClaims() } returns listOf(email)
            coEvery { interactiveAuthFlowSessionManager.listLockedClaims(session, listOf(email)) } returns emptyList()
            coEvery {
                passwordManager.hashPassword(
                    null,
                    missingDetailsId = "flow.password.sign_up.missing_password",
                    missingDescriptionId = "description.flow.password.sign_up.missing_password"
                )
            } throws recoverableBusinessExceptionOf(
                detailsId = "flow.password.sign_up.missing_password",
                descriptionId = "description.flow.password.sign_up.missing_password"
            )

            val exception = assertThrows<BusinessException> {
                manager.createAccountWithClaimsAndPassword(
                    session = session,
                    unfilteredUpdates = listOf(CollectedClaimUpdate(email, Optional.of("a@example.com"))),
                    password = null
                )
            }

            assertEquals("flow.password.sign_up.missing_password", exception.detailsId)
            coVerify(exactly = 0) { userManager.findTakenIdentifierOrNull(any(), any(), any()) }
            coVerify(exactly = 0) { userManager.createUser(any()) }
        }

    @Test
    fun `createAccountWithClaimsAndPassword - Saves the hash it computed before the identifier lookup`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val signedUp = mockk<OnGoingInteractiveFlowSession>()
        val email = claimOf("email")
        val updates = listOf(CollectedClaimUpdate(email, Optional.of("a@example.com")))
        val offered = mapOf("email" to "\"a@example.com\"")
        val oauth2 = mockk<InteractiveFlowSessionOAuth2> { every { invitationId } returns null }
        val hashed = HashedPassword(salt = byteArrayOf(1), hash = byteArrayOf(2))
        val passwordId = UUID.randomUUID()
        every { session.id } returns UUID.randomUUID()
        coEvery { oauth2Manager.fetchOAuth2(session) } returns oauth2
        coEvery { interactiveAuthFlowSessionManager.checkSignUpAllowed(oauth2, true) } returns Unit
        every { claimManager.listIdentifierClaims() } returns listOf(email)
        coEvery { interactiveAuthFlowSessionManager.listLockedClaims(session, listOf(email)) } returns emptyList()
        coEvery { passwordManager.hashPassword(password, any(), any()) } returns hashed
        every { collectedClaimManager.getIdentifierFoldedValuesIn(updates) } returns offered
        coEvery { userManager.findTakenIdentifierOrNull(null, listOf("email"), emptyMap()) } returns null
        coEvery { userManager.findTakenIdentifierOrNull(null, listOf("email"), offered) } returns null
        coEvery { userManager.createUser(session.id) } returns user
        coEvery { collectedClaimManager.update(user, updates) } returns emptyList()
        coEvery { passwordManager.createPassword(user, hashed) } returns passwordId
        coEvery { sessionManager.setAuthenticatedUserId(session, user.id, signedUp = true) } returns signedUp

        val result = manager.createAccountWithClaimsAndPassword(session, updates, password)

        assertSame(signedUp, result.first)
        assertEquals(passwordId, result.second)
        coVerifyOrder {
            passwordManager.hashPassword(password, any(), any())
            userManager.findTakenIdentifierOrNull(null, listOf("email"), offered)
            passwordManager.createPassword(user, hashed)
        }
    }

    @Test
    fun `createAccountWithClaimsAndPassword - Writes the locked value rather than the one submitted`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val signedUp = mockk<OnGoingInteractiveFlowSession>()
        val email = claimOf("email")
        val locked = LockedClaim(claim = email, value = "jane@enterprise.com")
        val lockedUpdates = listOf(CollectedClaimUpdate(email, Optional.of<Any>("jane@enterprise.com")))
        val offered = mapOf("email" to "jane@enterprise.com")
        val oauth2 = mockk<InteractiveFlowSessionOAuth2> { every { invitationId } returns null }
        val hashed = HashedPassword(salt = byteArrayOf(1), hash = byteArrayOf(2))
        every { session.id } returns sessionId
        coEvery { oauth2Manager.fetchOAuth2(session) } returns oauth2
        coEvery { interactiveAuthFlowSessionManager.checkSignUpAllowed(oauth2, true) } returns Unit
        every { claimManager.listIdentifierClaims() } returns listOf(email)
        coEvery { interactiveAuthFlowSessionManager.listLockedClaims(session, listOf(email)) } returns listOf(locked)
        coEvery { passwordManager.hashPassword(password, any(), any()) } returns hashed
        every { collectedClaimManager.getIdentifierFoldedValuesIn(lockedUpdates) } returns offered
        coEvery { userManager.findTakenIdentifierOrNull(null, listOf("email"), offered) } returns null
        coEvery { userManager.findTakenIdentifierOrNull(null, listOf("email"), emptyMap()) } returns null
        coEvery { userManager.createUser(sessionId) } returns user
        coEvery { collectedClaimManager.update(user, lockedUpdates) } returns emptyList()
        coEvery { passwordManager.createPassword(user, hashed) } returns passwordId
        coEvery { sessionManager.setAuthenticatedUserId(session, user.id, signedUp = true) } returns signedUp

        // The person left the locked claim out: the invitation carries its value.
        manager.createAccountWithClaimsAndPassword(session, emptyList(), password)

        coVerify { collectedClaimManager.update(user, lockedUpdates) }
    }

    @Test
    fun `checkForConflictingUsers - Fails the session when another account holds a locked value`() = runTest {
        val email = claimOf("email")
        val updates = listOf(
            CollectedClaimUpdate(email, Optional.of<Any>("jane@enterprise.com")),
            claimUpdate("phone_number", "+33612345678")
        )
        val offered = mapOf("email" to "jane@enterprise.com", "phone_number" to "+33612345678")
        val locked = LockedClaim(claim = email, value = "jane@enterprise.com")
        every { collectedClaimManager.getIdentifierFoldedValuesIn(updates) } returns offered
        coEvery {
            userManager.findTakenIdentifierOrNull(
                null, listOf("email", "phone_number"), mapOf("email" to "jane@enterprise.com")
            )
        } returns TakenIdentifier(claimId = "email", userId = ownerId)

        val exception = assertThrows<BusinessException> { manager.checkForConflictingUsers(updates, listOf(locked)) }

        assertEquals("flow.sign_up.locked_claim_taken", exception.detailsId)
        assertFalse(exception.recoverable)
        assertEquals("email", exception.values["claim"])
        // A typed value also taken is not what the person is told about: correcting it gets them nowhere.
        coVerify(exactly = 0) { userManager.findTakenIdentifierOrNull(null, any(), offered) }
    }

    @Test
    fun `checkForConflictingUsers - Keeps the person on the step when only a typed value is taken`() = runTest {
        val email = claimOf("email")
        val updates = listOf(
            CollectedClaimUpdate(email, Optional.of<Any>("jane@enterprise.com")),
            claimUpdate("phone_number", "+33612345678")
        )
        val offered = mapOf("email" to "jane@enterprise.com", "phone_number" to "+33612345678")
        val locked = LockedClaim(claim = email, value = "jane@enterprise.com")
        every { collectedClaimManager.getIdentifierFoldedValuesIn(updates) } returns offered
        coEvery {
            userManager.findTakenIdentifierOrNull(
                null, listOf("email", "phone_number"), mapOf("email" to "jane@enterprise.com")
            )
        } returns null
        coEvery {
            userManager.findTakenIdentifierOrNull(
                null, listOf("email", "phone_number"), mapOf("phone_number" to "+33612345678")
            )
        } returns TakenIdentifier(claimId = "phone_number", userId = ownerId)

        val exception = assertThrows<BusinessException> { manager.checkForConflictingUsers(updates, listOf(locked)) }

        assertEquals("flow.password.sign_up.existing", exception.detailsId)
        assertTrue(exception.recoverable)
    }

    private fun claimUpdate(claimId: String, value: String) = CollectedClaimUpdate(
        claim = claimOf(claimId),
        value = Optional.of(value)
    )

    private fun claimOf(claimId: String) = mockk<EnabledClaim> { every { id } returns claimId }

    @Test
    fun `signInWithPassword - Records where a normal sign-in established identity`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { this@mockk.userId } returns null
            every { steps } returns listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE)
            every { id } returns sessionId
        }
        val updated = mockk<OnGoingInteractiveFlowSession>()
        stubSuccessfulCredential()
        coEvery { oauth2Manager.setAuthenticationDate(updated, passwordId) } returns Unit
        coEvery { sessionManager.setAuthenticatedUserId(session, userId, any()) } returns updated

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
        coVerify(exactly = 0) { oauth2Manager.setAuthenticationDate(any(), any()) }
    }
}
