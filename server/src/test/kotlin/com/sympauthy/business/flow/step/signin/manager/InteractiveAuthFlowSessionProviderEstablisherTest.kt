package com.sympauthy.business.flow.step.signin.manager

import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.claim.manager.ClaimValueValidator
import com.sympauthy.business.claim.manager.CollectedClaimManager
import com.sympauthy.business.claim.model.CollectedClaimUpdate
import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.claim.model.OpenIdConnectClaimId
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.linkprovider.manager.InteractiveFlowSessionLinkProviderManager
import com.sympauthy.business.flow.type.oauth2authorize.manager.InteractiveAuthFlowSessionManager
import com.sympauthy.business.flow.type.oauth2authorize.manager.InteractiveFlowSessionOAuth2Manager
import com.sympauthy.business.flow.type.oauth2authorize.model.InteractiveFlowSessionOAuth2
import com.sympauthy.business.invitation.manager.InvitationManager
import com.sympauthy.business.invitation.model.LockedClaim
import com.sympauthy.business.provider.config.model.ProviderOAuth2Config
import com.sympauthy.business.provider.config.model.ProviderUserInfoConfig
import com.sympauthy.business.provider.manager.ProviderClaimsManager
import com.sympauthy.business.provider.model.EnabledProvider
import com.sympauthy.business.provider.model.ProviderUserInfo
import com.sympauthy.business.provider.model.RawProviderClaims
import com.sympauthy.business.user.manager.TakenIdentifier
import com.sympauthy.business.user.manager.UserManager
import com.sympauthy.business.user.model.User
import com.sympauthy.business.user.model.UserStatus
import com.sympauthy.config.model.EnabledAuthConfig
import com.sympauthy.data.repository.ObjectLockRepository
import com.sympauthy.platform.lock.HeldStripes
import com.sympauthy.platform.lock.LockManager
import com.sympauthy.platform.monitoring.telemetry.manager.LockMetrics
import io.mockk.*
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.opentelemetry.api.OpenTelemetry
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class InteractiveAuthFlowSessionProviderEstablisherTest {

    @MockK
    lateinit var oauth2Manager: InteractiveFlowSessionOAuth2Manager

    @MockK
    lateinit var interactiveAuthFlowSessionManager: InteractiveAuthFlowSessionManager

    @MockK
    lateinit var linkProviderManager: InteractiveFlowSessionLinkProviderManager

    @MockK
    lateinit var invitationManager: InvitationManager

    @MockK
    lateinit var userManager: UserManager

    @MockK
    lateinit var providerClaimsManager: ProviderClaimsManager

    @MockK
    lateinit var collectedClaimManager: CollectedClaimManager

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var claimValueValidator: ClaimValueValidator

    @MockK
    lateinit var uncheckedAuthConfig: EnabledAuthConfig

    /**
     * The real manager over stripes nothing else takes: what the tests below turn on is that the block
     * runs and that the subject is read again inside it, and a double answering for `withLock` would run
     * the block whether or not anything was ever locked.
     */
    @SpyK
    var lockManager: LockManager = LockManager(
        mockk<ObjectLockRepository>(relaxed = true), HeldStripes(), LockMetrics(OpenTelemetry.noop())
    )

    @InjectMockKs
    lateinit var establisher: InteractiveAuthFlowSessionProviderEstablisher

    private fun createProvider(): EnabledProvider {
        return EnabledProvider(
            id = "test-provider",
            name = "Test Provider",
            userInfo = mockk<ProviderUserInfoConfig>(),
            auth = mockk<ProviderOAuth2Config>()
        )
    }

    private val sessionId = UUID.randomUUID()

    private val session = mockk<OnGoingInteractiveFlowSession> {
        every { id } returns sessionId
    }
    /** The account a refusal names as holding the value, which reaches an operator and never the person refused. */
    private val ownerId = UUID.randomUUID()


    private fun createUser(sessionId: UUID? = null): User {
        return User(
            id = UUID.randomUUID(),
            status = UserStatus.ENABLED,
            creationDate = LocalDateTime.now(),
            sessionId = sessionId
        )
    }

    /**
     * The validator answering with the value it was handed, so that a test below turns on what the
     * establisher does with a cleaned value rather than on how a claim's own type cleans one.
     */
    private fun cleansAsSubmitted() {
        every { claimValueValidator.validateAndCleanValueForClaim(any(), any()) } answers {
            Optional.of(secondArg<Any>())
        }
    }

    /** The shared rule answering that nothing committed holds what the provider asserts. */
    private fun identifierValues(valuesByClaimId: Map<String, String>, takenClaimId: String? = null) {
        every { collectedClaimManager.getIdentifierFoldedValuesIn(any()) } returns valuesByClaimId
        coEvery {
            userManager.findTakenIdentifierOrNull(null, any(), valuesByClaimId)
        } returns takenClaimId?.let { TakenIdentifier(claimId = it, userId = ownerId) }
    }

    /** The email claim configured as the one identifier claim, answering [emailClaim]. */
    private fun identifiedByEmail(emailClaim: EnabledClaim) {
        every { uncheckedAuthConfig.identifierClaims } returns listOf(OpenIdConnectClaimId.EMAIL)
        every { claimManager.findByIdOrNull(OpenIdConnectClaimId.EMAIL) } returns emailClaim
    }

    /** The session's invitation locking no identifier claim, as a session started without one does. */
    private fun noLockedClaim() {
        every { claimManager.listIdentifierClaims() } returns emptyList()
        coEvery { interactiveAuthFlowSessionManager.listLockedClaims(session, emptyList()) } returns emptyList()
    }

    /** An authorization that carries no invitation and allows signing up. */
    private fun signUpAllowed() {
        val oauth2 = mockk<InteractiveFlowSessionOAuth2> {
            every { invitationId } returns null
        }
        coEvery { oauth2Manager.fetchOAuth2(session) } returns oauth2
        coJustRun { interactiveAuthFlowSessionManager.checkSignUpAllowed(oauth2, recoverable = false) }
    }

    /** The account [newUser] created for the asserted values, with its link written provisionally. */
    private fun createsUser(newUser: User, provider: EnabledProvider, providerUserInfo: RawProviderClaims) {
        coEvery { providerClaimsManager.findByProviderAndSubject(provider, providerUserInfo.subject) } returns null
        coEvery { userManager.createUser(sessionId) } returns newUser
        coJustRun { collectedClaimManager.update(newUser, any()) }
        coJustRun { providerClaimsManager.saveUserInfo(provider, newUser.id, sessionId, providerUserInfo) }
    }


    @Test
    @Suppress("MaxLineLength")
    fun `establishNewProviderUser - Gate the session on proving the account when merging enabled and identifier claims match`() =
        runTest {
            noLockedClaim()
            val provider = createProvider()
            val providerUserInfo = RawProviderClaims(subject = "sub-123", email = "user@example.com")
            val existingUser = createUser()
            val gated = mockk<OnGoingInteractiveFlowSession>()

            every { uncheckedAuthConfig.userMergingEnabled } returns true
            identifiedByEmail(mockk())
            cleansAsSubmitted()
            coEvery { userManager.findByIdentifierClaims(mapOf("email" to "user@example.com")) } returns existingUser
            coEvery {
                linkProviderManager.insertLinkProviderGates(session, existingUser, provider.id, "sub-123")
            } returns gated

            val result = establisher.establishNewProviderUser(session, provider, providerUserInfo)

            assertEquals(ProviderUserEstablishment.Gated(gated), result)
            // Signing in to an existing account is not a sign-up, and nothing is linked before it is proven.
            coVerify(exactly = 0) { interactiveAuthFlowSessionManager.checkSignUpAllowed(any(), any()) }
            coVerify(exactly = 0) { userManager.createUser(any()) }
            coVerify(exactly = 0) { providerClaimsManager.saveUserInfo(any(), any(), any(), any()) }
        }

    @Test
    fun `establishNewProviderUser - Match on every identifier claim the provider asserts`() = runTest {
        noLockedClaim()
        val provider = createProvider()
        val providerUserInfo = RawProviderClaims(
            subject = "sub-123",
            email = "user@example.com",
            phoneNumber = "+33612345678"
        )
        val existingUser = createUser()
        val gated = mockk<OnGoingInteractiveFlowSession>()

        every { uncheckedAuthConfig.userMergingEnabled } returns true
        every { uncheckedAuthConfig.identifierClaims } returns listOf(
            OpenIdConnectClaimId.EMAIL,
            OpenIdConnectClaimId.PHONE_NUMBER
        )
        every { claimManager.findByIdOrNull(OpenIdConnectClaimId.EMAIL) } returns mockk()
        every { claimManager.findByIdOrNull(OpenIdConnectClaimId.PHONE_NUMBER) } returns mockk()
        cleansAsSubmitted()
        coEvery {
            userManager.findByIdentifierClaims(mapOf("email" to "user@example.com", "phone_number" to "+33612345678"))
        } returns existingUser
        coEvery {
            linkProviderManager.insertLinkProviderGates(session, existingUser, provider.id, "sub-123")
        } returns gated

        val result = establisher.establishNewProviderUser(session, provider, providerUserInfo)

        assertEquals(ProviderUserEstablishment.Gated(gated), result)
    }

    @Test
    fun `establishNewProviderUser - Create new user when merging enabled but no existing user`() = runTest {
        noLockedClaim()
        val provider = createProvider()
        val providerUserInfo = RawProviderClaims(subject = "sub-123", email = "new@example.com")
        val newUser = createUser(sessionId = sessionId)
        val emailClaim = mockk<EnabledClaim>()

        every { uncheckedAuthConfig.userMergingEnabled } returns true
        identifiedByEmail(emailClaim)
        cleansAsSubmitted()
        coEvery { userManager.findByIdentifierClaims(mapOf("email" to "new@example.com")) } returns null
        identifierValues(mapOf("email" to "new@example.com"))
        signUpAllowed()
        createsUser(newUser, provider, providerUserInfo)

        val result = establisher.establishNewProviderUser(session, provider, providerUserInfo)

        assertEquals(ProviderUserEstablishment.Established(newUser.id), result)
        coVerify {
            collectedClaimManager.update(newUser, withArg { updates ->
                assertEquals(1, updates.size)
                assertEquals(emailClaim, updates[0].claim)
                assertEquals(Optional.of("new@example.com"), updates[0].value)
            })
        }
        coVerify(exactly = 0) { linkProviderManager.insertLinkProviderGates(any(), any(), any(), any()) }
    }

    @Test
    fun `establishNewProviderUser - Create new user without resolving when merging disabled`() = runTest {
        noLockedClaim()
        val provider = createProvider()
        val providerUserInfo = RawProviderClaims(subject = "sub-123", email = "new@example.com")
        val newUser = createUser(sessionId = sessionId)

        every { uncheckedAuthConfig.userMergingEnabled } returns false
        identifiedByEmail(mockk())
        cleansAsSubmitted()
        identifierValues(mapOf("email" to "new@example.com"))
        signUpAllowed()
        createsUser(newUser, provider, providerUserInfo)

        val result = establisher.establishNewProviderUser(session, provider, providerUserInfo)

        assertEquals(ProviderUserEstablishment.Established(newUser.id), result)
        coVerify(exactly = 0) { userManager.findByIdentifierClaims(any()) }
        coVerify { providerClaimsManager.saveUserInfo(provider, newUser.id, sessionId, providerUserInfo) }
    }

    @Test
    fun `establishNewProviderUser - Refuse a sign-up before reading the identity when merging disabled`() = runTest {
        noLockedClaim()
        val provider = createProvider()
        val providerUserInfo = RawProviderClaims(subject = "sub-123", email = null)
        val oauth2 = mockk<InteractiveFlowSessionOAuth2>()

        every { uncheckedAuthConfig.userMergingEnabled } returns false
        coEvery { oauth2Manager.fetchOAuth2(session) } returns oauth2
        coEvery {
            interactiveAuthFlowSessionManager.checkSignUpAllowed(oauth2, recoverable = false)
        } throws businessExceptionOf("flow.sign_up.not_allowed")

        val exception = assertThrows<BusinessException> {
            establisher.establishNewProviderUser(session, provider, providerUserInfo)
        }

        assertEquals("flow.sign_up.not_allowed", exception.detailsId)
        verify(exactly = 0) { claimManager.findByIdOrNull(any()) }
    }

    @Test
    fun `establishNewProviderUser - Throw when merging disabled and user already exists`() = runTest {
        noLockedClaim()
        val provider = createProvider()
        val providerUserInfo = RawProviderClaims(subject = "sub-123", email = "existing@example.com")

        every { uncheckedAuthConfig.userMergingEnabled } returns false
        identifiedByEmail(mockk())
        cleansAsSubmitted()
        identifierValues(mapOf("email" to "existing@example.com"), takenClaimId = "email")
        signUpAllowed()
        coEvery { providerClaimsManager.findByProviderAndSubject(provider, "sub-123") } returns null

        val exception = assertThrows<BusinessException> {
            establisher.establishNewProviderUser(session, provider, providerUserInfo)
        }

        assertEquals("user.create_with_provider.existing_user", exception.detailsId)
        assertEquals("email", exception.values["claim"])
        assertEquals(ownerId.toString(), exception.values["userId"])
        coVerify(exactly = 0) { userManager.createUser(any()) }
    }

    /** The session's invitation locking [emailClaim], the one identifier claim, at `jane@enterprise.com`. */
    private fun lockedEmail(emailClaim: EnabledClaim) {
        every { claimManager.listIdentifierClaims() } returns listOf(emailClaim)
        coEvery { interactiveAuthFlowSessionManager.listLockedClaims(session, listOf(emailClaim)) } returns
            listOf(LockedClaim(claim = emailClaim, value = "jane@enterprise.com"))
    }

    @Test
    fun `establishNewProviderUser - Create the account holding the locked value over the one asserted`() = runTest {
        val provider = createProvider()
        val providerUserInfo = RawProviderClaims(subject = "sub-123", email = "jane.doe@gmail.com")
        val newUser = createUser(sessionId = sessionId)
        val emailClaim = mockk<EnabledClaim> { every { id } returns OpenIdConnectClaimId.EMAIL }

        lockedEmail(emailClaim)
        every { uncheckedAuthConfig.userMergingEnabled } returns false
        identifiedByEmail(emailClaim)
        every { claimValueValidator.cleanValueForClaimOrNull(emailClaim, "jane.doe@gmail.com") } returns
            "jane.doe@gmail.com"
        identifierValues(mapOf("email" to "jane@enterprise.com"))
        signUpAllowed()
        createsUser(newUser, provider, providerUserInfo)

        establisher.establishNewProviderUser(session, provider, providerUserInfo)

        coVerify {
            collectedClaimManager.update(
                newUser,
                listOf(CollectedClaimUpdate(emailClaim, Optional.of<Any>("jane@enterprise.com")))
            )
        }
    }

    @Test
    fun `establishNewProviderUser - Create the account holding the locked value the provider asserts none of`() =
        runTest {
            val provider = createProvider()
            val providerUserInfo = RawProviderClaims(subject = "sub-123", email = null)
            val newUser = createUser(sessionId = sessionId)
            val emailClaim = mockk<EnabledClaim> { every { id } returns OpenIdConnectClaimId.EMAIL }

            lockedEmail(emailClaim)
            every { uncheckedAuthConfig.userMergingEnabled } returns false
            identifiedByEmail(emailClaim)
            identifierValues(mapOf("email" to "jane@enterprise.com"))
            signUpAllowed()
            createsUser(newUser, provider, providerUserInfo)

            val result = establisher.establishNewProviderUser(session, provider, providerUserInfo)

            assertEquals(ProviderUserEstablishment.Established(newUser.id), result)
        }

    @Test
    fun `establishNewProviderUser - Look an account up by what the provider asserts, never the locked value`() =
        runTest {
            val provider = createProvider()
            val providerUserInfo = RawProviderClaims(subject = "sub-123", email = null)
            val newUser = createUser(sessionId = sessionId)
            val emailClaim = mockk<EnabledClaim> { every { id } returns OpenIdConnectClaimId.EMAIL }

            lockedEmail(emailClaim)
            every { uncheckedAuthConfig.userMergingEnabled } returns true
            identifiedByEmail(emailClaim)
            identifierValues(mapOf("email" to "jane@enterprise.com"))
            signUpAllowed()
            createsUser(newUser, provider, providerUserInfo)
            // The provider asserted nothing for the one identifier claim, so the look-up is given nothing.
            coEvery { userManager.findByIdentifierClaims(emptyMap()) } returns null

            val result = establisher.establishNewProviderUser(session, provider, providerUserInfo)

            assertEquals(ProviderUserEstablishment.Established(newUser.id), result)
        }

    @Test
    fun `establishNewProviderUser - Throw when identifier claim not provided by provider`() = runTest {
        noLockedClaim()
        val provider = createProvider()
        every { uncheckedAuthConfig.userMergingEnabled } returns true
        val providerUserInfo = RawProviderClaims(subject = "sub-123", email = null)

        identifiedByEmail(mockk())

        val exception = assertThrows<BusinessException> {
            establisher.establishNewProviderUser(session, provider, providerUserInfo)
        }

        assertEquals("user.create_with_provider.missing_identifier_claim", exception.detailsId)
        assertEquals("email", exception.values["claim"])
    }

    @Test
    fun `establishNewProviderUser - Throw when an asserted value cleans away to nothing`() = runTest {
        noLockedClaim()
        val provider = createProvider()
        every { uncheckedAuthConfig.userMergingEnabled } returns true
        val providerUserInfo = RawProviderClaims(subject = "sub-123", email = "   ")
        val emailClaim = mockk<EnabledClaim>()

        identifiedByEmail(emailClaim)
        every { claimValueValidator.validateAndCleanValueForClaim(emailClaim, "   ") } returns Optional.empty()

        val exception = assertThrows<BusinessException> {
            establisher.establishNewProviderUser(session, provider, providerUserInfo)
        }

        // A value that is no value is a claim the provider asserted nothing for.
        assertEquals("user.create_with_provider.missing_identifier_claim", exception.detailsId)
        assertEquals("email", exception.values["claim"])
    }

    @Test
    fun `establishNewProviderUser - Throw when identifier claim not configured`() = runTest {
        noLockedClaim()
        val provider = createProvider()
        every { uncheckedAuthConfig.userMergingEnabled } returns true
        val providerUserInfo = RawProviderClaims(subject = "sub-123", email = "user@example.com")

        every { uncheckedAuthConfig.identifierClaims } returns listOf(OpenIdConnectClaimId.EMAIL)
        every { claimManager.findByIdOrNull(OpenIdConnectClaimId.EMAIL) } returns null

        val exception = assertThrows<BusinessException> {
            establisher.establishNewProviderUser(session, provider, providerUserInfo)
        }

        assertEquals("user.create_with_provider.missing_identifier_claim_config", exception.detailsId)
        assertEquals("email", exception.values["claim"])
    }

    @Test
    fun `establishNewProviderUser - Resolve and write the value the claim cleans the asserted one to`() = runTest {
        noLockedClaim()
        val provider = createProvider()
        val providerUserInfo = RawProviderClaims(subject = "sub-123", email = " New@Example.COM ")
        val newUser = createUser(sessionId = sessionId)
        val emailClaim = mockk<EnabledClaim>()

        every { uncheckedAuthConfig.userMergingEnabled } returns true
        identifiedByEmail(emailClaim)
        every {
            claimValueValidator.validateAndCleanValueForClaim(emailClaim, " New@Example.COM ")
        } returns Optional.of("new@example.com")
        coEvery { userManager.findByIdentifierClaims(mapOf("email" to "new@example.com")) } returns null
        identifierValues(mapOf("email" to "new@example.com"))
        signUpAllowed()
        createsUser(newUser, provider, providerUserInfo)

        establisher.establishNewProviderUser(session, provider, providerUserInfo)

        // The spelling the provider sent is an identity nothing this server stores would ever reach:
        // what is resolved against, written and then compared on is the one the claim cleans it to.
        coVerify {
            userManager.findByIdentifierClaims(mapOf("email" to "new@example.com"))
            collectedClaimManager.update(newUser, withArg { updates ->
                assertEquals(Optional.of("new@example.com"), updates.single().value)
            })
        }
    }

    @Test
    fun `createUserWithProviderUserInfo - Create with multiple identifier claims`() = runTest {
        val provider = createProvider()
        val providerUserInfo = RawProviderClaims(
            subject = "sub-123",
            email = "new@example.com",
            phoneNumber = "+33612345678"
        )
        val newUser = createUser(sessionId = sessionId)
        val emailClaim = mockk<EnabledClaim>()
        val phoneClaim = mockk<EnabledClaim>()

        every { uncheckedAuthConfig.identifierClaims } returns listOf(
            OpenIdConnectClaimId.EMAIL,
            OpenIdConnectClaimId.PHONE_NUMBER
        )
        identifierValues(mapOf("email" to "new@example.com", "phone_number" to "+33612345678"))
        createsUser(newUser, provider, providerUserInfo)

        val result = establisher.createUserWithProviderUserInfo(
            sessionId,
            mapOf(
                OpenIdConnectClaimId.EMAIL to (emailClaim to "new@example.com"),
                OpenIdConnectClaimId.PHONE_NUMBER to (phoneClaim to "+33612345678")
            ),
            provider,
            providerUserInfo
        )

        assertSame(newUser, result)
        coVerify {
            collectedClaimManager.update(newUser, withArg { updates ->
                assertEquals(2, updates.size)
                assertTrue(updates.any { it.claim == emailClaim && it.value == Optional.of("new@example.com") })
                assertTrue(updates.any { it.claim == phoneClaim && it.value == Optional.of("+33612345678") })
            })
        }
        coVerify { providerClaimsManager.saveUserInfo(provider, newUser.id, sessionId, providerUserInfo) }
    }

    @Test
    fun `createUserWithProviderUserInfo - Refuse when one asserted value is owned and the rest are free`() = runTest {
        val provider = createProvider()
        val providerUserInfo = RawProviderClaims(
            subject = "sub-123",
            email = "taken@example.com",
            phoneNumber = "+33612345678"
        )
        val asserted = mapOf(
            "email" to "taken@example.com",
            "phone_number" to "+33612345678"
        )

        every { uncheckedAuthConfig.identifierClaims } returns listOf(
            OpenIdConnectClaimId.EMAIL,
            OpenIdConnectClaimId.PHONE_NUMBER
        )
        coEvery { providerClaimsManager.findByProviderAndSubject(provider, "sub-123") } returns null
        every { collectedClaimManager.getIdentifierFoldedValuesIn(any()) } returns asserted
        coEvery {
            userManager.findTakenIdentifierOrNull(
                null,
                listOf(OpenIdConnectClaimId.EMAIL, OpenIdConnectClaimId.PHONE_NUMBER),
                asserted
            )
        } returns TakenIdentifier(claimId = OpenIdConnectClaimId.EMAIL, userId = ownerId)

        val exception = assertThrows<BusinessException> {
            establisher.createUserWithProviderUserInfo(
                sessionId,
                mapOf(
                    OpenIdConnectClaimId.EMAIL to (mockk<EnabledClaim>() to "taken@example.com"),
                    OpenIdConnectClaimId.PHONE_NUMBER to (mockk<EnabledClaim>() to "+33612345678")
                ),
                provider,
                providerUserInfo
            )
        }

        // The account created over that address would have died at its own promotion instead.
        assertEquals("user.create_with_provider.existing_user", exception.detailsId)
        assertEquals(OpenIdConnectClaimId.EMAIL, exception.values["claim"])
        assertEquals(ownerId.toString(), exception.values["userId"])
        coVerify(exactly = 0) { userManager.createUser(any()) }
    }

    @Test
    fun `createUserWithProviderUserInfo - Throw when the subject was linked while the callback ran`() = runTest {
        val provider = createProvider()
        val providerUserInfo = RawProviderClaims(subject = "sub-123", email = "new@example.com")

        coEvery {
            providerClaimsManager.findByProviderAndSubject(provider, "sub-123")
        } returns mockk<ProviderUserInfo>()

        val exception = assertThrows<BusinessException> {
            establisher.createUserWithProviderUserInfo(
                sessionId,
                mapOf(OpenIdConnectClaimId.EMAIL to (mockk<EnabledClaim>() to "new@example.com")),
                provider,
                providerUserInfo
            )
        }

        assertEquals("user.create_with_provider.subject_taken", exception.detailsId)
        assertTrue(exception.recoverable)
        coVerify(exactly = 0) { userManager.createUser(any()) }
        coVerify(exactly = 0) { providerClaimsManager.saveUserInfo(any(), any(), any(), any()) }
    }
}
