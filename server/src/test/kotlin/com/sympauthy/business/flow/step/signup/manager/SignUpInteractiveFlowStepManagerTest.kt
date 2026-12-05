package com.sympauthy.business.flow.step.signup.manager

import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.claim.manager.CollectedClaimManager
import com.sympauthy.business.claim.model.CollectedClaimUpdate
import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.type.oauth2authorize.manager.InteractiveAuthFlowSessionManager
import com.sympauthy.business.flow.type.oauth2authorize.manager.InteractiveFlowSessionOAuth2Manager
import com.sympauthy.business.flow.type.oauth2authorize.model.InteractiveFlowSessionOAuth2
import com.sympauthy.business.invitation.manager.InvitationManager
import com.sympauthy.business.invitation.model.LockedClaim
import com.sympauthy.business.password.manager.PasswordManager
import com.sympauthy.business.password.model.HashedPassword
import com.sympauthy.business.securitycontext.edge.model.observedRequestOf
import com.sympauthy.business.securitycontext.manager.UserSecurityContextManager
import com.sympauthy.business.user.manager.TakenIdentifier
import com.sympauthy.business.user.manager.UserManager
import com.sympauthy.business.user.model.User
import com.sympauthy.business.user.model.UserStatus
import com.sympauthy.config.model.AuthConfig
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics.Companion.AUTHENTICATION_ATTEMPTS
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
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.Optional
import java.util.UUID

@ExtendWith(MockKExtension::class)
class InteractiveFlowSessionSignUpManagerTest {

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var oauth2Manager: InteractiveFlowSessionOAuth2Manager

    @MockK(relaxed = true)
    lateinit var userSecurityContextManager: UserSecurityContextManager

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var collectedClaimManager: CollectedClaimManager

    @MockK
    lateinit var invitationManager: InvitationManager

    @MockK
    lateinit var passwordManager: PasswordManager

    @MockK
    lateinit var interactiveAuthFlowSessionManager: InteractiveAuthFlowSessionManager

    @MockK
    lateinit var userManager: UserManager

    @MockK
    lateinit var uncheckedAuthConfig: AuthConfig

    private val metrics = InMemoryMetrics()

    @SpyK
    var authenticationMetrics = AuthenticationMetrics(metrics.openTelemetry)

    lateinit var manager: InteractiveFlowSessionSignUpManager

    @BeforeEach
    fun createManager() {
        manager = spyk(
            InteractiveFlowSessionSignUpManager(
                sessionManager = sessionManager,
                oauth2Manager = oauth2Manager,
                userSecurityContextManager = userSecurityContextManager,
                claimManager = claimManager,
                collectedClaimManager = collectedClaimManager,
                invitationManager = invitationManager,
                passwordManager = passwordManager,
                interactiveAuthFlowSessionManager = interactiveAuthFlowSessionManager,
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

    /** The password the account is created with, which the authorization records as the one proven. */
    private val passwordId = UUID.randomUUID()

    private val user = User(
        id = UUID.randomUUID(),
        status = UserStatus.ENABLED,
        creationDate = LocalDateTime.now(),
        sessionId = null
    )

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
                InteractiveFlowStep.SIGN_IN,
                InteractiveFlowStep.CLAIMS,
                InteractiveFlowStep.CLAIMS_VALIDATION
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
                every { steps } returns listOf(
                    InteractiveFlowStep.SIGN_UP,
                    InteractiveFlowStep.CLAIMS,
                    InteractiveFlowStep.CLAIMS_VALIDATION
                )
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
        every { session.id } returns sessionId
        coEvery { oauth2Manager.fetchOAuth2(session) } returns oauth2
        coEvery { interactiveAuthFlowSessionManager.checkSignUpAllowed(oauth2, true) } returns Unit
        every { claimManager.listIdentifierClaims() } returns listOf(email)
        coEvery { interactiveAuthFlowSessionManager.listLockedClaims(session, listOf(email)) } returns emptyList()
        coEvery { passwordManager.hashPassword(password, any(), any()) } returns hashed
        every { collectedClaimManager.getIdentifierFoldedValuesIn(updates) } returns offered
        coEvery { userManager.findTakenIdentifierOrNull(null, listOf("email"), emptyMap()) } returns null
        coEvery { userManager.findTakenIdentifierOrNull(null, listOf("email"), offered) } returns null
        coEvery { userManager.createUser(sessionId) } returns user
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

    private fun claimUpdate(claimId: String, value: String) = CollectedClaimUpdate(
        claim = claimOf(claimId),
        value = Optional.of(value)
    )

    private fun claimOf(claimId: String) = mockk<EnabledClaim> { every { id } returns claimId }
}
