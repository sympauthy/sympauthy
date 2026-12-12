package com.sympauthy.business.user

import com.sympauthy.business.audit.AuditAuthFactor
import com.sympauthy.business.audit.AuditCause
import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.audit.AuditUserChanges
import com.sympauthy.business.claim.ClaimDataType
import com.sympauthy.business.claim.ClaimManager
import com.sympauthy.business.claim.ClaimValueMapper
import com.sympauthy.business.claim.EnabledClaim
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.mfa.PasskeyAttachment
import com.sympauthy.business.mfa.PasskeyMapper
import com.sympauthy.business.provider.ProviderUserInfoMapper
import com.sympauthy.business.sharedsignals.CredentialType
import com.sympauthy.data.claim.CollectedClaimEntity
import com.sympauthy.data.claim.CollectedClaimRepository
import com.sympauthy.data.lock.ObjectLockRepository
import com.sympauthy.data.mfa.PasskeyEntity
import com.sympauthy.data.mfa.PasskeyRepository
import com.sympauthy.data.mfa.TotpEnrollmentRepository
import com.sympauthy.data.password.PasswordRepository
import com.sympauthy.data.provider.ProviderUserInfoEntity
import com.sympauthy.data.provider.ProviderUserInfoEntityId
import com.sympauthy.data.provider.ProviderUserInfoRepository
import com.sympauthy.data.user.UserEntity
import com.sympauthy.data.user.UserRepository
import com.sympauthy.data.validationcode.ValidationCodeRepository
import com.sympauthy.platform.lock.HeldStripes
import com.sympauthy.platform.lock.LockKey
import com.sympauthy.platform.lock.LockManager
import com.sympauthy.platform.telemetry.JobMetrics
import com.sympauthy.platform.telemetry.LockMetrics
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.opentelemetry.api.OpenTelemetry
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class ProvisionalAccountManagerTest {

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var userManager: UserManager

    @MockK
    lateinit var userRepository: UserRepository

    @MockK
    lateinit var passwordRepository: PasswordRepository

    @MockK
    lateinit var collectedClaimRepository: CollectedClaimRepository

    @MockK
    lateinit var providerUserInfoRepository: ProviderUserInfoRepository

    @MockK
    lateinit var totpEnrollmentRepository: TotpEnrollmentRepository

    @MockK
    lateinit var passkeyRepository: PasskeyRepository

    @MockK
    lateinit var validationCodeRepository: ValidationCodeRepository

    /**
     * The lock manager is the real one over a mocked stripe table, rather than a double answering
     * whatever it is asked: what these tests have to see is which rows a promotion takes and when, and a
     * stubbed `withLock` would run the block and prove neither.
     */
    @MockK(relaxed = true)
    lateinit var objectLockRepository: ObjectLockRepository

    @MockK
    lateinit var claimValueMapper: ClaimValueMapper

    @MockK(relaxed = true)
    lateinit var auditManager: AuditManager

    lateinit var manager: ProvisionalAccountManager

    private val sessionId = UUID.randomUUID()
    private val userId = UUID.randomUUID()
    private val session by lazy {
        mockk<OnGoingInteractiveFlowSession> {
            every { id } returns sessionId
            every { userId } returns this@ProvisionalAccountManagerTest.userId
        }
    }
    /** The account a refusal names as holding the value, which reaches an operator and never the person refused. */
    private val ownerId = UUID.randomUUID()


    @BeforeEach
    fun setUp() {
        manager = ProvisionalAccountManager(
            claimManager = claimManager,
            claimValueMapper = claimValueMapper,
            userManager = userManager,
            lockManager = LockManager(objectLockRepository, HeldStripes(), LockMetrics(OpenTelemetry.noop())),
            userRepository = userRepository,
            passwordRepository = passwordRepository,
            collectedClaimRepository = collectedClaimRepository,
            providerUserInfoRepository = providerUserInfoRepository,
            validationCodeRepository = validationCodeRepository,
            totpEnrollmentRepository = totpEnrollmentRepository,
            passkeyRepository = passkeyRepository,
            passkeyMapper = PasskeyMapper(),
            providerUserInfoMapper = ProviderUserInfoMapper(),
            auditManager = auditManager,
            jobMetrics = JobMetrics(OpenTelemetry.noop())
        )
    }

    @Test
    fun `promote - Clears the session of every table the account owns`() = runTest {
        provisionalUser()
        noIdentifierClaim()
        coEvery { providerUserInfoRepository.findByUserId(userId) } returns emptyList()
        coEvery { passwordRepository.clearSessionId(userId, sessionId) } returns 1
        coEvery { collectedClaimRepository.clearSessionId(userId, sessionId) } returns 2
        coEvery { providerUserInfoRepository.clearSessionId(userId, sessionId) } returns 0
        coEvery { totpEnrollmentRepository.clearSessionId(userId, sessionId) } returns 0
        coEvery { passkeyRepository.clearSessionId(userId, sessionId) } returns 0
        coEvery { userRepository.clearSessionId(userId, sessionId) } returns 1
        nothingGivenAtSignUp()

        manager.promote(session)

        coVerifyOrder {
            passwordRepository.clearSessionId(userId, sessionId)
            collectedClaimRepository.clearSessionId(userId, sessionId)
            providerUserInfoRepository.clearSessionId(userId, sessionId)
            totpEnrollmentRepository.clearSessionId(userId, sessionId)
            passkeyRepository.clearSessionId(userId, sessionId)
            userRepository.clearSessionId(userId, sessionId)
        }
    }

    @Test
    fun `promote - Does nothing when the session signed no account up`() = runTest {
        coEvery { userRepository.findByIdAndSessionId(userId, sessionId) } returns null

        manager.promote(session)

        coVerify(exactly = 0) { userRepository.clearSessionId(any(), any()) }
        coVerify(exactly = 0) { collectedClaimRepository.clearSessionId(any(), any()) }
    }

    @Test
    fun `promote - Does nothing when the session holds no user`() = runTest {
        val sessionWithoutUser = mockk<OnGoingInteractiveFlowSession> {
            every { id } returns sessionId
            every { userId } returns null
        }

        manager.promote(sessionWithoutUser)

        coVerify(exactly = 0) { userRepository.findByIdAndSessionId(any(), any()) }
        coVerify(exactly = 0) { userRepository.clearSessionId(any(), any()) }
    }

    @Test
    fun `promote - Refuses when a committed account has taken an identifier claim`() = runTest {
        provisionalUser()
        identifierClaims("email")
        coEvery {
            collectedClaimRepository.findByUserIdAndClaimInList(userId, listOf("email"))
        } returns listOf(claimEntity("email", "taken@example.com"))
        stubFoldOf("email", "taken@example.com")
        coEvery {
            userManager.findTakenIdentifierOrNull(
                userId, listOf("email"), mapOf("email" to "taken@example.com")
            )
        } returns TakenIdentifier(claimId = "email", userId = ownerId)
        coEvery { providerUserInfoRepository.findByUserId(userId) } returns emptyList()

        val exception = assertThrows<BusinessException> { manager.promote(session) }

        assertEquals("user.promote.identifier_taken", exception.detailsId)
        assertEquals("email", exception.values["claim"])
        assertEquals(ownerId.toString(), exception.values["userId"])
        coVerify(exactly = 0) { userRepository.clearSessionId(any(), any()) }
        // The key names the folded value, which is what the check it protects compares on. Which row a
        // key maps to is LockKeyTest's; that it is this key is this test's.
        coVerifyOrder {
            objectLockRepository.lock(LockKey.IdentifierValue("taken@example.com").stripe)
            userManager.findTakenIdentifierOrNull(
                userId, listOf("email"), mapOf("email" to "taken@example.com")
            )
        }
    }

    @Test
    fun `promote - Refuses when a committed account has taken a provider identity`() = runTest {
        provisionalUser()
        noIdentifierClaim()
        coEvery { providerUserInfoRepository.findByUserId(userId) } returns listOf(link("discord", "subject-1"))
        coEvery {
            providerUserInfoRepository.findByProviderIdAndSubjectAndSessionIdIsNull("discord", "subject-1")
        } returns link("discord", "subject-1")

        val exception = assertThrows<BusinessException> { manager.promote(session) }

        assertEquals("user.promote.provider_subject_taken", exception.detailsId)
        assertEquals("discord", exception.values["providerId"])
        coVerify(exactly = 0) { userRepository.clearSessionId(any(), any()) }
        coVerifyOrder {
            objectLockRepository.lock(LockKey.ProviderSubject("discord", "subject-1").stripe)
            providerUserInfoRepository.findByProviderIdAndSubjectAndSessionIdIsNull("discord", "subject-1")
        }
    }

    @Test
    fun `promote - Proceeds when no committed account holds the provider identity`() = runTest {
        provisionalUser()
        noIdentifierClaim()
        coEvery { providerUserInfoRepository.findByUserId(userId) } returns listOf(link("discord", "subject-1"))
        coEvery {
            providerUserInfoRepository.findByProviderIdAndSubjectAndSessionIdIsNull("discord", "subject-1")
        } returns null
        coEvery { passwordRepository.clearSessionId(userId, sessionId) } returns 0
        coEvery { collectedClaimRepository.clearSessionId(userId, sessionId) } returns 1
        coEvery { providerUserInfoRepository.clearSessionId(userId, sessionId) } returns 1
        coEvery { totpEnrollmentRepository.clearSessionId(userId, sessionId) } returns 0
        coEvery { passkeyRepository.clearSessionId(userId, sessionId) } returns 0
        coEvery { userRepository.clearSessionId(userId, sessionId) } returns 1
        nothingGivenAtSignUp()

        manager.promote(session)

        coVerify { userRepository.clearSessionId(userId, sessionId) }
    }

    @Test
    fun `promote - Record the account created, what its person gave it and the second factor it enrolled`() =
        runTest {
            provisionalUser()
            noIdentifierClaim()
            coEvery { providerUserInfoRepository.findByUserId(userId) } returns listOf(
                link("discord", "subject-1").copy(email = "ada@discord.example.com")
            )
            coEvery {
                providerUserInfoRepository.findByProviderIdAndSubjectAndSessionIdIsNull("discord", "subject-1")
            } returns null
            coEvery { passwordRepository.clearSessionId(userId, sessionId) } returns 0
            coEvery { collectedClaimRepository.clearSessionId(userId, sessionId) } returns 3
            coEvery { providerUserInfoRepository.clearSessionId(userId, sessionId) } returns 1
            coEvery { totpEnrollmentRepository.clearSessionId(userId, sessionId) } returns 1
            coEvery { passkeyRepository.clearSessionId(userId, sessionId) } returns 0
            coEvery { userRepository.clearSessionId(userId, sessionId) } returns 1
            coEvery { collectedClaimRepository.findByUserId(userId) } returns listOf(
                claimEntity("email", "ada@discord.example.com"),
                claimEntity("nickname", "ada", verified = true),
                claimEntity("website", "https://ada.example.com")
            )
            coEvery { totpEnrollmentRepository.findByUserIdAndConfirmedDateIsNotNull(userId) } returns listOf(mockk())
            coEvery { passkeyRepository.findByUserId(userId) } returns listOf(
                PasskeyEntity(
                    userId = userId,
                    credentialId = ByteArray(16),
                    attestedCredentialData = ByteArray(64),
                    authenticatorAttachment = PasskeyAttachment.CROSS_PLATFORM.name,
                    creationDate = LocalDateTime.now(),
                    sessionId = sessionId
                ).apply { id = UUID.randomUUID() }
            )

            manager.promote(session)

            coVerifyOrder {
                userRepository.clearSessionId(userId, sessionId)
                auditManager.recordUserCreated(userId)
                auditManager.recordUserUpdated(
                    userId,
                    AuditUserChanges(
                        claimsChanged = listOf("nickname", "website"),
                        claimsValidated = listOf("nickname"),
                        providerLinked = "discord"
                    ),
                    AuditCause.Person(userId)
                )
                auditManager.recordMfaFactorEnabled(userId, AuditAuthFactor.OTP, CredentialType.APP)
                auditManager.recordMfaFactorEnabled(userId, AuditAuthFactor.WEBAUTHN, CredentialType.FIDO2_ROAMING)
            }
        }

    @Test
    fun `promote - Record no second factor for an account that enrolled none`() = runTest {
        provisionalUser()
        noIdentifierClaim()
        coEvery { providerUserInfoRepository.findByUserId(userId) } returns emptyList()
        coEvery { passwordRepository.clearSessionId(userId, sessionId) } returns 1
        coEvery { collectedClaimRepository.clearSessionId(userId, sessionId) } returns 0
        coEvery { providerUserInfoRepository.clearSessionId(userId, sessionId) } returns 0
        coEvery { totpEnrollmentRepository.clearSessionId(userId, sessionId) } returns 0
        coEvery { passkeyRepository.clearSessionId(userId, sessionId) } returns 0
        coEvery { userRepository.clearSessionId(userId, sessionId) } returns 1
        nothingGivenAtSignUp()

        manager.promote(session)

        coVerify { auditManager.recordUserCreated(userId) }
        coVerify(exactly = 0) { auditManager.recordMfaFactorEnabled(any(), any(), any()) }
    }

    @Test
    fun `promote - Record nothing for a promotion refused`() = runTest {
        provisionalUser()
        noIdentifierClaim()
        coEvery { providerUserInfoRepository.findByUserId(userId) } returns listOf(link("discord", "subject-1"))
        coEvery {
            providerUserInfoRepository.findByProviderIdAndSubjectAndSessionIdIsNull("discord", "subject-1")
        } returns link("discord", "subject-1")

        assertThrows<BusinessException> { manager.promote(session) }

        coVerify(exactly = 0) { auditManager.recordUserCreated(any()) }
    }

    @Test
    fun `deleteAbandoned - Removes every row the account owns before the account`() = runTest {
        val abandonedId = UUID.randomUUID()
        coEvery { userRepository.findAbandoned() } returns listOf(abandonedUser(abandonedId))
        coEvery { passwordRepository.deleteByUserIdInAndSessionIdIsNotNull(listOf(abandonedId)) } returns 1
        coEvery { collectedClaimRepository.deleteByUserIdInAndSessionIdIsNotNull(listOf(abandonedId)) } returns 2
        coEvery { providerUserInfoRepository.deleteByUserIdInAndSessionIdIsNotNull(listOf(abandonedId)) } returns 0
        coEvery { totpEnrollmentRepository.deleteByUserIdInAndSessionIdIsNotNull(listOf(abandonedId)) } returns 0
        coEvery { passkeyRepository.deleteByUserIdInAndSessionIdIsNotNull(listOf(abandonedId)) } returns 0
        coEvery { userRepository.deleteByIdInAndSessionIdIsNotNull(listOf(abandonedId)) } returns 1

        assertEquals(1, manager.deleteAbandoned())

        coVerifyOrder {
            passwordRepository.deleteByUserIdInAndSessionIdIsNotNull(listOf(abandonedId))
            collectedClaimRepository.deleteByUserIdInAndSessionIdIsNotNull(listOf(abandonedId))
            providerUserInfoRepository.deleteByUserIdInAndSessionIdIsNotNull(listOf(abandonedId))
            totpEnrollmentRepository.deleteByUserIdInAndSessionIdIsNotNull(listOf(abandonedId))
            passkeyRepository.deleteByUserIdInAndSessionIdIsNotNull(listOf(abandonedId))
            userRepository.deleteByIdInAndSessionIdIsNotNull(listOf(abandonedId))
        }
    }

    @Test
    fun `deleteAbandoned - Touches no table when nothing was abandoned`() = runTest {
        coEvery { userRepository.findAbandoned() } returns emptyList()

        assertEquals(0, manager.deleteAbandoned())

        coVerify(exactly = 0) { passwordRepository.deleteByUserIdInAndSessionIdIsNotNull(any()) }
        coVerify(exactly = 0) { userRepository.deleteByIdInAndSessionIdIsNotNull(any()) }
    }

    /** The session signing the account up, which no longer names it by the time it is discarded. */
    private val signingUp by lazy { mockk<OnGoingInteractiveFlowSession> { every { id } returns sessionId } }

    @Test
    fun `discard - Removes the codes the account was sent and every row it owns before the account`() = runTest {
        provisionalUser()
        val userIds = listOf(userId)
        coEvery { validationCodeRepository.deleteByUserIdAndSessionId(userId, sessionId) } returns 1
        coEvery { passwordRepository.deleteByUserIdInAndSessionIdIsNotNull(userIds) } returns 1
        coEvery { collectedClaimRepository.deleteByUserIdInAndSessionIdIsNotNull(userIds) } returns 2
        coEvery { providerUserInfoRepository.deleteByUserIdInAndSessionIdIsNotNull(userIds) } returns 0
        coEvery { totpEnrollmentRepository.deleteByUserIdInAndSessionIdIsNotNull(userIds) } returns 0
        coEvery { passkeyRepository.deleteByUserIdInAndSessionIdIsNotNull(userIds) } returns 0
        coEvery { userRepository.deleteByIdInAndSessionIdIsNotNull(userIds) } returns 1

        manager.discard(signingUp, userId)

        coVerifyOrder {
            validationCodeRepository.deleteByUserIdAndSessionId(userId, sessionId)
            passwordRepository.deleteByUserIdInAndSessionIdIsNotNull(userIds)
            collectedClaimRepository.deleteByUserIdInAndSessionIdIsNotNull(userIds)
            providerUserInfoRepository.deleteByUserIdInAndSessionIdIsNotNull(userIds)
            totpEnrollmentRepository.deleteByUserIdInAndSessionIdIsNotNull(userIds)
            passkeyRepository.deleteByUserIdInAndSessionIdIsNotNull(userIds)
            userRepository.deleteByIdInAndSessionIdIsNotNull(userIds)
        }
    }

    @Test
    fun `discard - Deletes nothing of an account the session is not signing up`() = runTest {
        coEvery { userRepository.findByIdAndSessionId(userId, sessionId) } returns null

        manager.discard(signingUp, userId)

        coVerify(exactly = 0) { validationCodeRepository.deleteByUserIdAndSessionId(any(), any()) }
        coVerify(exactly = 0) { userRepository.deleteByIdInAndSessionIdIsNotNull(any()) }
    }

    private fun abandonedUser(id: UUID) = UserEntity(
        status = "ENABLED",
        creationDate = LocalDateTime.now(),
        sessionId = UUID.randomUUID()
    ).apply { this.id = id }

    private fun provisionalUser() {
        coEvery { userRepository.findByIdAndSessionId(userId, sessionId) } returns UserEntity(
            status = "ENABLED",
            creationDate = LocalDateTime.now(),
            sessionId = sessionId
        )
    }

    /** The sign-up gave the account no claim and enrolled no second factor. */
    private fun nothingGivenAtSignUp() {
        coEvery { collectedClaimRepository.findByUserId(userId) } returns emptyList()
        coEvery { totpEnrollmentRepository.findByUserIdAndConfirmedDateIsNotNull(userId) } returns emptyList()
        coEvery { passkeyRepository.findByUserId(userId) } returns emptyList()
    }

    private fun noIdentifierClaim() {
        every { claimManager.listIdentifierClaims() } returns emptyList()
        coEvery { userManager.findTakenIdentifierOrNull(userId, emptyList(), emptyMap()) } returns null
    }

    @Test
    fun `promote - Proceeds when the identifier the account holds is still free`() = runTest {
        provisionalUser()
        identifierClaims("email")
        coEvery {
            collectedClaimRepository.findByUserIdAndClaimInList(userId, listOf("email"))
        } returns listOf(claimEntity("email", "free@example.com"))
        stubFoldOf("email", "free@example.com")
        coEvery {
            userManager.findTakenIdentifierOrNull(
                userId, listOf("email"), mapOf("email" to "free@example.com")
            )
        } returns null
        coEvery { providerUserInfoRepository.findByUserId(userId) } returns emptyList()
        coEvery { passwordRepository.clearSessionId(userId, sessionId) } returns 1
        coEvery { collectedClaimRepository.clearSessionId(userId, sessionId) } returns 1
        coEvery { providerUserInfoRepository.clearSessionId(userId, sessionId) } returns 0
        coEvery { totpEnrollmentRepository.clearSessionId(userId, sessionId) } returns 0
        coEvery { passkeyRepository.clearSessionId(userId, sessionId) } returns 0
        coEvery { userRepository.clearSessionId(userId, sessionId) } returns 1
        nothingGivenAtSignUp()

        manager.promote(session)

        coVerify { userRepository.clearSessionId(userId, sessionId) }
        coVerify { objectLockRepository.lock(LockKey.User(userId).stripe) }
        coVerifyOrder {
            objectLockRepository.lock(LockKey.IdentifierValue("free@example.com").stripe)
            userManager.findTakenIdentifierOrNull(any(), any(), any())
            userRepository.clearSessionId(userId, sessionId)
        }
    }

    @Test
    fun `promote - Takes no lock for an account holding no identity to take`() = runTest {
        provisionalUser()
        noIdentifierClaim()
        coEvery { providerUserInfoRepository.findByUserId(userId) } returns emptyList()
        coEvery { passwordRepository.clearSessionId(userId, sessionId) } returns 1
        coEvery { collectedClaimRepository.clearSessionId(userId, sessionId) } returns 0
        coEvery { providerUserInfoRepository.clearSessionId(userId, sessionId) } returns 0
        coEvery { totpEnrollmentRepository.clearSessionId(userId, sessionId) } returns 0
        coEvery { passkeyRepository.clearSessionId(userId, sessionId) } returns 0
        coEvery { userRepository.clearSessionId(userId, sessionId) } returns 1
        nothingGivenAtSignUp()

        manager.promote(session)

        coVerify(exactly = 0) { objectLockRepository.lock(any()) }
    }

    private fun identifierClaims(vararg ids: String) {
        every { claimManager.listIdentifierClaims() } returns ids.map { id ->
            mockk<EnabledClaim> { every { this@mockk.id } returns id }
        }
    }

    /**
     * The claim [claim] of the account being promoted, and the mapper answering the folded value the
     * promotion recovers from it — the row carries a key, not the fold.
     */
    private fun stubFoldOf(claim: String, value: String) {
        every { claimManager.findByIdOrNull(claim) } returns mockk { every { dataType } returns ClaimDataType.STRING }
        every { claimValueMapper.toFoldedValueOfStored(value, ClaimDataType.STRING) } returns value
    }

    private fun claimEntity(claim: String, value: String, verified: Boolean? = null) = CollectedClaimEntity(
        userId = userId,
        claim = claim,
        value = value,
        foldedEqualityHash = value.hashCode().toLong(),
        verified = verified,
        collectionDate = LocalDateTime.now(),
        verificationDate = null,
        sessionId = sessionId
    )

    private fun link(providerId: String, subject: String) = ProviderUserInfoEntity(
        id = ProviderUserInfoEntityId(providerId = providerId, userId = userId),
        linkDate = LocalDateTime.now(),
        fetchDate = LocalDateTime.now(),
        changeDate = LocalDateTime.now(),
        subject = subject,
        sessionId = sessionId
    )
}
