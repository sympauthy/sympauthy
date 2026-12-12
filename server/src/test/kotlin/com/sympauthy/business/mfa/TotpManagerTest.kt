package com.sympauthy.business.mfa

import com.sympauthy.business.audit.AuditAuthFactor
import com.sympauthy.business.audit.AuditCause
import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.sharedsignals.CredentialType
import com.sympauthy.business.user.User
import com.sympauthy.data.lock.ObjectLockRepository
import com.sympauthy.data.mfa.TotpEnrollmentEntity
import com.sympauthy.data.mfa.TotpEnrollmentRepository
import com.sympauthy.platform.lock.HeldStripes
import com.sympauthy.platform.lock.LockKey
import com.sympauthy.platform.lock.LockManager
import com.sympauthy.platform.random.RandomGenerator
import com.sympauthy.platform.telemetry.LockMetrics
import io.mockk.*
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.opentelemetry.api.OpenTelemetry
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@Suppress("unused")
@ExtendWith(MockKExtension::class)
class TotpManagerTest {

    @MockK
    lateinit var randomGenerator: RandomGenerator

    @MockK
    lateinit var totpEnrollmentRepository: TotpEnrollmentRepository

    @MockK
    lateinit var totpEnrollmentMapper: TotpEnrollmentMapper

    private val objectLockRepository = mockk<ObjectLockRepository>(relaxed = true)

    @SpyK
    var lockManager = LockManager(objectLockRepository, HeldStripes(), LockMetrics(OpenTelemetry.noop()))

    @MockK(relaxed = true)
    lateinit var auditManager: AuditManager

    @InjectMockKs
    lateinit var manager: TotpManager

    private val userId = UUID.randomUUID()
    private val sessionId = UUID.randomUUID()
    private val user = mockk<User> { every { id } returns userId }
    private val session = mockk<OnGoingInteractiveFlowSession> { every { id } returns sessionId }

    companion object {
        /** RFC 4226 Appendix D test secret: "12345678901234567890" as ASCII bytes. */
        val RFC_SECRET = "12345678901234567890".toByteArray(Charsets.US_ASCII)
    }

    @Test
    fun `generateCode - Returns correct code for RFC 4226 counter 0`() {
        assertEquals("755224", manager.generateCode(RFC_SECRET, 0))
    }

    @Test
    fun `generateCode - Returns correct code for RFC 4226 counter 1`() {
        assertEquals("287082", manager.generateCode(RFC_SECRET, 1))
    }

    @Test
    fun `generateCode - Returns correct code for RFC 4226 counter 2`() {
        assertEquals("359152", manager.generateCode(RFC_SECRET, 2))
    }

    @Test
    fun `generateCode - Always returns a 6-digit string`() {
        for (counter in 0L..9L) {
            val code = manager.generateCode(RFC_SECRET, counter)
            assertEquals(6, code.length, "Code for counter $counter should be 6 digits")
            assertTrue(code.all { it.isDigit() }, "Code for counter $counter should be numeric")
        }
    }

    @Test
    fun `isCodeValid - Returns true for code at current step`() {
        val currentStep = System.currentTimeMillis() / 1000 / TotpManager.TIME_STEP_SECONDS
        assertTrue(manager.isCodeValid(RFC_SECRET, manager.generateCode(RFC_SECRET, currentStep)))
    }

    @Test
    fun `isCodeValid - Returns true for code at previous step within clock skew`() {
        val currentStep = System.currentTimeMillis() / 1000 / TotpManager.TIME_STEP_SECONDS
        assertTrue(manager.isCodeValid(RFC_SECRET, manager.generateCode(RFC_SECRET, currentStep - 1)))
    }

    @Test
    fun `isCodeValid - Returns true for code at next step within clock skew`() {
        val currentStep = System.currentTimeMillis() / 1000 / TotpManager.TIME_STEP_SECONDS
        assertTrue(manager.isCodeValid(RFC_SECRET, manager.generateCode(RFC_SECRET, currentStep + 1)))
    }

    @Test
    fun `isCodeValid - Returns false for code beyond clock skew`() {
        val currentStep = System.currentTimeMillis() / 1000 / TotpManager.TIME_STEP_SECONDS
        val tooOldStep = currentStep - (TotpManager.CLOCK_SKEW_STEPS + 1)
        assertFalse(manager.isCodeValid(RFC_SECRET, manager.generateCode(RFC_SECRET, tooOldStep)))
    }

    @Test
    fun `encodeSecretToBase32 - Encodes RFC 4226 test secret correctly`() {
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", manager.encodeSecretToBase32(RFC_SECRET))
    }

    @Test
    fun `encodeSecretToBase32 - Pads output to a multiple of 8 characters`() {
        val encoded = manager.encodeSecretToBase32(byteArrayOf(0x00))
        assertEquals(0, encoded.length % 8)
        assertEquals("AA======", encoded)
    }

    @Test
    fun `buildOtpauthUri - Builds correctly formatted URI`() {
        val uri = manager.buildOtpauthUri("SympAuthy", "user@example.com", RFC_SECRET)
        assertTrue(uri.startsWith("otpauth://totp/"))
        assertTrue(uri.contains("secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"))
        assertTrue(uri.contains("issuer=SympAuthy"))
    }

    @Test
    fun `buildOtpauthUri - URL-encodes special characters in account`() {
        val uri = manager.buildOtpauthUri("SympAuthy", "user@example.com", RFC_SECRET)
        assertTrue(uri.contains("user%40example.com"))
    }

    @Test
    fun `getOrInitiatePendingEnrollment - Returns the pending enrollment of the session rather than replacing it`() =
        runTest {
            val pendingEntity = mockk<TotpEnrollmentEntity>()
            val enrollment = mockk<TotpEnrollment>()

            coEvery {
                totpEnrollmentRepository.findByUserIdAndEnrollingSessionId(userId, sessionId)
            } returns listOf(pendingEntity)
            every { totpEnrollmentMapper.toTotpEnrollment(pendingEntity) } returns enrollment

            val result = manager.getOrInitiatePendingEnrollment(user, session)

            assertSame(enrollment, result)
            coVerifyOrder {
                objectLockRepository.lock(LockKey.User(userId).stripe)
                totpEnrollmentRepository.findByUserIdAndEnrollingSessionId(userId, sessionId)
            }
            coVerify(exactly = 0) { totpEnrollmentRepository.save(any()) }
        }

    @Test
    fun `getOrInitiatePendingEnrollment - Initiates an enrollment for the session when it has none pending`() =
        runTest {
            val newSecret = ByteArray(TotpManager.SECRET_LENGTH_IN_BYTES)
            val savedEntity = mockk<TotpEnrollmentEntity>()
            val enrollment = mockk<TotpEnrollment>()

            every { user.sessionId } returns null
            coEvery {
                totpEnrollmentRepository.findByUserIdAndEnrollingSessionId(userId, sessionId)
            } returns emptyList()
            every { randomGenerator.generate(TotpManager.SECRET_LENGTH_IN_BYTES) } returns newSecret
            val entitySlot = slot<TotpEnrollmentEntity>()
            coEvery { totpEnrollmentRepository.save(capture(entitySlot)) } returns savedEntity
            every { totpEnrollmentMapper.toTotpEnrollment(savedEntity) } returns enrollment

            val result = manager.getOrInitiatePendingEnrollment(user, session)

            assertSame(enrollment, result)
            assertSame(newSecret, entitySlot.captured.secret)
            assertEquals(sessionId, entitySlot.captured.enrollingSessionId)
            assertNull(entitySlot.captured.confirmedDate)
            coVerifyOrder {
                objectLockRepository.lock(LockKey.User(userId).stripe)
                totpEnrollmentRepository.findByUserIdAndEnrollingSessionId(userId, sessionId)
                totpEnrollmentRepository.save(any())
            }
        }

    @Test
    fun `confirmEnrollment - Returns null and does not update for invalid code`() = runTest {
        val currentStep = System.currentTimeMillis() / 1000 / TotpManager.TIME_STEP_SECONDS
        val invalidCode = manager.generateCode(RFC_SECRET, currentStep - 100)
        val enrollment = mockk<TotpEnrollment> { every { secret } returns RFC_SECRET }

        val result = manager.confirmEnrollment(enrollment, invalidCode)

        assertNull(result)
        coVerify(exactly = 0) { totpEnrollmentRepository.confirm(any(), any()) }
        coVerify(exactly = 0) { totpEnrollmentRepository.deleteByUserIdAndConfirmedDateIsNull(any()) }
    }

    @Test
    fun `confirmEnrollment - Confirms the enrollment, then deletes the other pending ones, for valid code`() = runTest {
        val enrollmentId = UUID.randomUUID()
        val currentStep = System.currentTimeMillis() / 1000 / TotpManager.TIME_STEP_SECONDS
        val validCode = manager.generateCode(RFC_SECRET, currentStep)
        val enrollment = TotpEnrollment(
            id = enrollmentId,
            userId = userId,
            secret = RFC_SECRET,
            creationDate = LocalDateTime.now(),
            confirmedDate = null
        )
        val updatedEntity = mockk<TotpEnrollmentEntity> { every { sessionId } returns null }
        val updatedEnrollment = mockk<TotpEnrollment>()

        coJustRun { totpEnrollmentRepository.confirm(enrollmentId, any()) }
        coEvery { totpEnrollmentRepository.deleteByUserIdAndConfirmedDateIsNull(userId) } returns 1
        coEvery { totpEnrollmentRepository.findById(enrollmentId) } returns updatedEntity
        every { totpEnrollmentMapper.toTotpEnrollment(updatedEntity) } returns updatedEnrollment

        val result = manager.confirmEnrollment(enrollment, validCode)

        assertSame(updatedEnrollment, result)
        coVerifyOrder {
            objectLockRepository.lock(LockKey.User(userId).stripe)
            totpEnrollmentRepository.confirm(enrollmentId, any())
            totpEnrollmentRepository.deleteByUserIdAndConfirmedDateIsNull(userId)
            auditManager.recordMfaFactorEnabled(userId, AuditAuthFactor.OTP, CredentialType.APP)
        }
    }

    @Test
    fun `confirmEnrollment - Record nothing for an enrollment of an account still being signed up`() = runTest {
        val enrollmentId = UUID.randomUUID()
        val currentStep = System.currentTimeMillis() / 1000 / TotpManager.TIME_STEP_SECONDS
        val validCode = manager.generateCode(RFC_SECRET, currentStep)
        val enrollment = TotpEnrollment(
            id = enrollmentId,
            userId = userId,
            secret = RFC_SECRET,
            creationDate = LocalDateTime.now(),
            confirmedDate = null
        )
        val updatedEntity = mockk<TotpEnrollmentEntity> {
            every { this@mockk.sessionId } returns this@TotpManagerTest.sessionId
        }

        coJustRun { totpEnrollmentRepository.confirm(enrollmentId, any()) }
        coEvery { totpEnrollmentRepository.deleteByUserIdAndConfirmedDateIsNull(userId) } returns 1
        coEvery { totpEnrollmentRepository.findById(enrollmentId) } returns updatedEntity
        every { totpEnrollmentMapper.toTotpEnrollment(updatedEntity) } returns mockk()

        manager.confirmEnrollment(enrollment, validCode)

        coVerify(exactly = 0) { auditManager.recordMfaFactorEnabled(any(), any(), any()) }
    }

    @Test
    fun `isCodeValidForUser - Returns false when there are no confirmed enrollments`() = runTest {
        val userId = UUID.randomUUID()
        coEvery { totpEnrollmentRepository.findByUserIdAndConfirmedDateIsNotNull(userId) } returns emptyList()

        assertFalse(manager.isCodeValidForUser(mockk { every { id } returns userId }, "123456"))
    }

    @Test
    fun `isCodeValidForUser - Returns true when code matches a confirmed enrollment`() = runTest {
        val userId = UUID.randomUUID()
        val currentStep = System.currentTimeMillis() / 1000 / TotpManager.TIME_STEP_SECONDS
        val validCode = manager.generateCode(RFC_SECRET, currentStep)
        val entity = mockk<TotpEnrollmentEntity> { every { secret } returns RFC_SECRET }

        coEvery { totpEnrollmentRepository.findByUserIdAndConfirmedDateIsNotNull(userId) } returns listOf(entity)

        assertTrue(manager.isCodeValidForUser(mockk { every { id } returns userId }, validCode))
    }

    @Test
    fun `isCodeValidForUser - Returns false when code does not match any enrollment`() = runTest {
        val userId = UUID.randomUUID()
        val currentStep = System.currentTimeMillis() / 1000 / TotpManager.TIME_STEP_SECONDS
        val invalidCode = manager.generateCode(RFC_SECRET, currentStep - 100)
        val entity = mockk<TotpEnrollmentEntity> { every { secret } returns RFC_SECRET }

        coEvery { totpEnrollmentRepository.findByUserIdAndConfirmedDateIsNotNull(userId) } returns listOf(entity)

        assertFalse(manager.isCodeValidForUser(mockk { every { id } returns userId }, invalidCode))
    }

    @Test
    fun `findConfirmedEnrollmentOrNull - Returns enrollment when found and confirmed`() = runTest {
        val enrollmentId = UUID.randomUUID()
        val entity = mockk<TotpEnrollmentEntity> {
            every { confirmedDate } returns java.time.LocalDateTime.now()
        }
        val enrollment = mockk<TotpEnrollment>()

        coEvery { totpEnrollmentRepository.findByIdAndSessionIdIsNull(enrollmentId) } returns entity
        every { totpEnrollmentMapper.toTotpEnrollment(entity) } returns enrollment

        val result = manager.findConfirmedEnrollmentOrNull(enrollmentId)

        assertSame(enrollment, result)
    }

    @Test
    fun `findConfirmedEnrollmentOrNull - Returns null when not found`() = runTest {
        val enrollmentId = UUID.randomUUID()

        coEvery { totpEnrollmentRepository.findByIdAndSessionIdIsNull(enrollmentId) } returns null

        assertNull(manager.findConfirmedEnrollmentOrNull(enrollmentId))
    }

    @Test
    fun `findConfirmedEnrollmentOrNull - Returns null when found but not confirmed`() = runTest {
        val enrollmentId = UUID.randomUUID()
        val entity = mockk<TotpEnrollmentEntity> {
            every { confirmedDate } returns null
        }

        coEvery { totpEnrollmentRepository.findByIdAndSessionIdIsNull(enrollmentId) } returns entity

        assertNull(manager.findConfirmedEnrollmentOrNull(enrollmentId))
    }

    @Test
    fun `deleteEnrollment - Deletes enrollment by id and records it removed by the cause`() = runTest {
        val enrollmentId = UUID.randomUUID()
        val enrollment = mockk<TotpEnrollment> {
            every { id } returns enrollmentId
            every { this@mockk.userId } returns this@TotpManagerTest.userId
        }
        val cause = AuditCause.Administrator(UUID.randomUUID())

        coEvery { totpEnrollmentRepository.deleteById(enrollmentId) } returns 1

        manager.deleteEnrollment(enrollment, cause)

        coVerify { totpEnrollmentRepository.deleteById(enrollmentId) }
        coVerify { auditManager.recordMfaFactorDisabled(userId, cause, AuditAuthFactor.OTP, CredentialType.APP) }
    }

    @Test
    fun `findConfirmedEnrollments - Returns mapped list of confirmed enrollments`() = runTest {
        val userId = UUID.randomUUID()
        val entity1 = mockk<TotpEnrollmentEntity>()
        val entity2 = mockk<TotpEnrollmentEntity>()
        val enrollment1 = mockk<TotpEnrollment>()
        val enrollment2 = mockk<TotpEnrollment>()

        coEvery { totpEnrollmentRepository.findByUserIdAndConfirmedDateIsNotNull(userId) } returns listOf(
            entity1,
            entity2
        )
        every { totpEnrollmentMapper.toTotpEnrollment(entity1) } returns enrollment1
        every { totpEnrollmentMapper.toTotpEnrollment(entity2) } returns enrollment2

        val result = manager.findConfirmedEnrollments(userId)

        assertEquals(2, result.size)
        assertSame(enrollment1, result[0])
        assertSame(enrollment2, result[1])
    }

    @Test
    fun `findEnrolledUserIds - Answers the accounts holding a confirmed enrollment`() = runTest {
        val enrolled = UUID.randomUUID()
        val other = UUID.randomUUID()
        coEvery { totpEnrollmentRepository.findConfirmedUserIdsByUserIdIn(listOf(enrolled, other)) } returns
            listOf(enrolled)

        assertEquals(setOf(enrolled), manager.findEnrolledUserIds(listOf(enrolled, other)))
    }

    @Test
    fun `findEnrolledUserIds - Reads nothing for no account`() = runTest {
        assertEquals(emptySet<UUID>(), manager.findEnrolledUserIds(emptyList()))

        coVerify(exactly = 0) { totpEnrollmentRepository.findConfirmedUserIdsByUserIdIn(any()) }
    }
}
