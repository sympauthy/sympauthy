package com.sympauthy.business.password

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserStatus
import com.sympauthy.config.advanced.EnabledAdvancedConfig
import com.sympauthy.config.auth.ByPasswordConfig
import com.sympauthy.config.auth.EnabledAuthConfig
import com.sympauthy.data.lock.ObjectLockRepository
import com.sympauthy.data.password.PasswordEntity
import com.sympauthy.data.password.PasswordRepository
import com.sympauthy.platform.lock.HeldStripes
import com.sympauthy.platform.lock.LockKey
import com.sympauthy.platform.lock.LockManager
import com.sympauthy.platform.random.RandomGenerator
import com.sympauthy.platform.telemetry.LockMetrics
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.verify
import io.opentelemetry.api.OpenTelemetry
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.NullSource
import org.junit.jupiter.params.provider.ValueSource
import java.time.LocalDateTime
import java.time.LocalDateTime.now
import java.util.*

@Suppress("unused")
@ExtendWith(MockKExtension::class)
class PasswordManagerTest {

    @MockK
    lateinit var hashGenerator: PasswordHashGenerator

    @MockK
    lateinit var randomGenerator: RandomGenerator

    @MockK
    lateinit var passwordRepository: PasswordRepository

    @MockK
    lateinit var uncheckedAdvancedConfig: EnabledAdvancedConfig

    @MockK
    lateinit var uncheckedAuthConfig: EnabledAuthConfig

    private val objectLockRepository = mockk<ObjectLockRepository>(relaxed = true)

    @SpyK
    var lockManager = LockManager(objectLockRepository, HeldStripes(), LockMetrics(OpenTelemetry.noop()))

    @InjectMockKs
    lateinit var manager: PasswordManager

    private fun givenPasswordRules(vararg rules: PasswordRule) {
        every { uncheckedAuthConfig.byPassword } returns
            ByPasswordConfig(enabled = true, passwordRules = rules.toList())
    }

    @Test
    fun `validatePassword - Accept a password as long as the minimum`() {
        givenPasswordRules(PasswordRule.MinLength(15))

        assertDoesNotThrow { manager.validatePassword(normalizedPasswordOf("a".repeat(15))) }
    }

    @Test
    fun `validatePassword - Refuse a password shorter than the minimum, naming it`() {
        givenPasswordRules(PasswordRule.MinLength(15))

        val exception = assertThrows<BusinessException> {
            manager.validatePassword(normalizedPasswordOf("a".repeat(14)))
        }

        assertEquals("flow.password.too_short", exception.detailsId)
        assertTrue(exception.recoverable)
        assertEquals(mapOf("minLength" to "15"), exception.values)
    }

    @Test
    fun `validatePassword - Accept a password of any length where no maximum is set`() {
        givenPasswordRules(PasswordRule.MinLength(15))

        assertDoesNotThrow { manager.validatePassword(normalizedPasswordOf("a".repeat(10_000))) }
    }

    @Test
    fun `validatePassword - Refuse a password longer than the maximum, naming it`() {
        givenPasswordRules(PasswordRule.MinLength(15), PasswordRule.MaxLength(128))

        assertDoesNotThrow { manager.validatePassword(normalizedPasswordOf("a".repeat(128))) }
        val exception = assertThrows<BusinessException> {
            manager.validatePassword(normalizedPasswordOf("a".repeat(129)))
        }

        assertEquals("flow.password.too_long", exception.detailsId)
        assertTrue(exception.recoverable)
        assertEquals(mapOf("maxLength" to "128"), exception.values)
    }

    @Test
    fun `validatePassword - Count a character outside the Basic Multilingual Plane once`() {
        givenPasswordRules(PasswordRule.MinLength(4))
        val grinning = String(Character.toChars(0x1F600))

        assertDoesNotThrow { manager.validatePassword(normalizedPasswordOf(grinning.repeat(4))) }
        val exception = assertThrows<BusinessException> {
            manager.validatePassword(normalizedPasswordOf(grinning.repeat(3)))
        }
        assertEquals("flow.password.too_short", exception.detailsId)
    }

    private suspend fun hashPassword(password: String?) =
        manager.hashPassword(password, missingDetailsId = MISSING, missingDescriptionId = "description.$MISSING")

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = ["", "                    "])
    fun `hashPassword - Refuse a blank password under the code passed, before drawing a salt`(blank: String?) =
        runTest {
            val exception = assertThrows<BusinessException> {
                hashPassword(blank)
            }

            assertEquals(MISSING, exception.detailsId)
            assertEquals("description.$MISSING", exception.descriptionId)
            assertTrue(exception.recoverable)
            verify(exactly = 0) { randomGenerator.generate(any()) }
        }

    @Test
    fun `hashPassword - Refuse a password the rules refuse, before drawing a salt`() = runTest {
        givenPasswordRules(PasswordRule.MinLength(15))

        val exception = assertThrows<BusinessException> {
            hashPassword("short")
        }

        assertEquals("flow.password.too_short", exception.detailsId)
        verify(exactly = 0) { randomGenerator.generate(any()) }
        coVerify(exactly = 0) { hashGenerator.hash(any(), any(), any()) }
    }

    @Test
    fun `hashPassword - Refuse an unpaired surrogate before the rules and before drawing a salt`() = runTest {
        val exception = assertThrows<BusinessException> {
            hashPassword("pass${UNPAIRED_SURROGATE}word")
        }

        assertEquals("flow.password.unpaired_surrogate", exception.detailsId)
        assertEquals("description.flow.password.unpaired_surrogate", exception.descriptionId)
        assertTrue(exception.recoverable)
        verify(exactly = 0) { uncheckedAuthConfig.byPassword }
        verify(exactly = 0) { randomGenerator.generate(any()) }
    }

    @Test
    fun `hashPassword - Refuse an unassigned code point before the rules and before drawing a salt`() =
        runTest {
            val exception = assertThrows<BusinessException> {
                hashPassword("a$unassignedCodePoint")
            }

            assertEquals("flow.password.unassigned_code_point", exception.detailsId)
            assertEquals("description.flow.password.unassigned_code_point", exception.descriptionId)
            assertTrue(exception.recoverable)
            verify(exactly = 0) { uncheckedAuthConfig.byPassword }
            verify(exactly = 0) { randomGenerator.generate(any()) }
        }

    @Test
    fun `hashPassword - Refuse too many combining marks in a row before the rules, naming the limit`() = runTest {
        val exception = assertThrows<BusinessException> {
            hashPassword("a" + "\u0301".repeat(NormalizedPassword.MAX_COMBINING_MARKS_IN_A_ROW + 1))
        }

        assertEquals("flow.password.too_many_combining_marks", exception.detailsId)
        assertEquals("description.flow.password.too_many_combining_marks", exception.descriptionId)
        assertTrue(exception.recoverable)
        assertEquals(
            mapOf("maxCombiningMarks" to "${NormalizedPassword.MAX_COMBINING_MARKS_IN_A_ROW}"),
            exception.values
        )
        verify(exactly = 0) { uncheckedAuthConfig.byPassword }
        verify(exactly = 0) { randomGenerator.generate(any()) }
    }

    @Test
    fun `hashPassword - Hold the rules to the length of the normal form`() = runTest {
        givenPasswordRules(PasswordRule.MinLength(15))

        val exception = assertThrows<BusinessException> {
            hashPassword("e\u0301".repeat(14))
        }

        assertEquals("flow.password.too_short", exception.detailsId)
    }

    @Test
    fun `hashPassword - Hash the normal form of the password`() = runTest {
        givenPasswordRules(PasswordRule.MinLength(15))
        val salt = byteArrayOf(1)
        val hash = byteArrayOf(2)
        every { uncheckedAdvancedConfig.hashConfig } returns mockk { every { saltLengthInBytes } returns 1 }
        every { randomGenerator.generate(1) } returns salt
        coEvery {
            hashGenerator.hash(normalizedPasswordOf("\u00E9".repeat(15)), salt, PasswordHashGenerator.CREATE)
        } returns hash

        val hashed = hashPassword("e\u0301".repeat(15))

        assertSame(hash, hashed.hash)
    }

    @Test
    fun `hashPassword - Hash a password the rules accept under a salt of its own`() = runTest {
        givenPasswordRules(PasswordRule.MinLength(15))
        val password = "a".repeat(15)
        val salt = byteArrayOf(1)
        val hash = byteArrayOf(2)
        every { uncheckedAdvancedConfig.hashConfig } returns mockk { every { saltLengthInBytes } returns 1 }
        every { randomGenerator.generate(1) } returns salt
        coEvery { hashGenerator.hash(normalizedPasswordOf(password), salt, PasswordHashGenerator.CREATE) } returns hash

        val hashed = hashPassword(password)

        assertSame(salt, hashed.salt)
        assertSame(hash, hashed.hash)
    }

    @Test
    fun `isPasswordMatching - Return true if matching`() = runTest {
        val password = "test"
        val testSalt = byteArrayOf(1)
        val testHashedPassword = byteArrayOf(2)
        val entity = mockk<PasswordEntity> {
            every { salt } returns testSalt
            every { hashedPassword } returns testHashedPassword
        }

        coEvery {
            hashGenerator.hash(normalizedPasswordOf(password), testSalt, PasswordHashGenerator.VERIFY)
        } returns testHashedPassword.copyOf()

        assertTrue(manager.isPasswordMatching(entity, normalizedPasswordOf(password)))
    }

    @Test
    fun `isPasswordMatching - Return false if not matching`() = runTest {
        val password = "test"
        val testSalt = byteArrayOf(1)
        val entity = mockk<PasswordEntity> {
            every { salt } returns testSalt
            every { hashedPassword } returns byteArrayOf(2)
        }

        coEvery {
            hashGenerator.hash(normalizedPasswordOf(password), testSalt, PasswordHashGenerator.VERIFY)
        } returns byteArrayOf(3)

        assertFalse(manager.isPasswordMatching(entity, normalizedPasswordOf(password)))
    }

    private val user = User(id = UUID.randomUUID(), status = UserStatus.ENABLED, creationDate = now(), sessionId = null)

    private fun stored(id: UUID, hash: Byte, expirationDate: LocalDateTime? = null) = PasswordEntity(
        userId = user.id,
        salt = byteArrayOf(hash),
        hashedPassword = byteArrayOf(hash),
        creationDate = now(),
        expirationDate = expirationDate,
        sessionId = null
    ).apply { this.id = id }

    @Test
    fun `findMatchingPasswordIdOrNull - Return the password the end-user typed`() = runTest {
        val other = stored(UUID.randomUUID(), hash = 1)
        val matching = stored(UUID.randomUUID(), hash = 2)
        coEvery { passwordRepository.findByUserId(user.id) } returns listOf(other, matching)
        coEvery {
            hashGenerator.hash(normalizedPasswordOf("typed"), any(), PasswordHashGenerator.VERIFY)
        } returns byteArrayOf(2)

        assertEquals(matching.id, manager.findMatchingPasswordIdOrNull(user, "typed"))
    }

    @Test
    fun `findMatchingPasswordIdOrNull - Compare the normal form of the password typed`() = runTest {
        val matching = stored(UUID.randomUUID(), hash = 2)
        coEvery { passwordRepository.findByUserId(user.id) } returns listOf(matching)
        coEvery {
            hashGenerator.hash(normalizedPasswordOf(COMPOSED), any(), PasswordHashGenerator.VERIFY)
        } returns byteArrayOf(2)

        assertEquals(matching.id, manager.findMatchingPasswordIdOrNull(user, DECOMPOSED))
    }

    @Test
    fun `findMatchingPasswordIdOrNull - Return null for an unassigned code point, whatever is stored`() =
        runTest {
            assertNull(manager.findMatchingPasswordIdOrNull(user, "typed$unassignedCodePoint"))
            coVerify(exactly = 0) { passwordRepository.findByUserId(any()) }
            coVerify(exactly = 0) { hashGenerator.hash(any(), any(), any()) }
        }

    @Test
    fun `findMatchingPasswordIdOrNull - Return null for an unpaired surrogate, whatever is stored`() = runTest {
        assertNull(manager.findMatchingPasswordIdOrNull(user, "pass${UNPAIRED_SURROGATE}word"))
        coVerify(exactly = 0) { passwordRepository.findByUserId(any()) }
        coVerify(exactly = 0) { hashGenerator.hash(any(), any(), any()) }
    }

    @Test
    fun `findMatchingPasswordIdOrNull - Return null where only an expired password matches`() = runTest {
        val expired = stored(UUID.randomUUID(), hash = 2, expirationDate = now().minusDays(1))
        coEvery { passwordRepository.findByUserId(user.id) } returns listOf(expired)

        assertNull(manager.findMatchingPasswordIdOrNull(user, "typed"))
    }

    @Test
    fun `replacePasswords - Delete every other password, expired or not, before storing the new one`() = runTest {
        val replaced = stored(UUID.randomUUID(), hash = 1)
        val expired = stored(UUID.randomUUID(), hash = 2, expirationDate = now().minusDays(1))
        val newId = UUID.randomUUID()
        coEvery { passwordRepository.findByUserId(user.id) } returns listOf(replaced, expired)
        coEvery { passwordRepository.deleteByIdIn(listOf(replaced.id!!, expired.id!!)) } returns 2
        coEvery { passwordRepository.save(any()) } answers { firstArg<PasswordEntity>().apply { id = newId } }

        val replacement = manager.replacePasswords(user, HashedPassword(byteArrayOf(3), byteArrayOf(4)))

        assertEquals(newId, replacement.passwordId)
        assertEquals(listOf(replaced.id, expired.id), replacement.replacedPasswordIds)
        coVerifyOrder {
            objectLockRepository.lock(LockKey.User(user.id).stripe)
            passwordRepository.findByUserId(user.id)
            passwordRepository.deleteByIdIn(any())
            passwordRepository.save(match { it.hashedPassword.contentEquals(byteArrayOf(4)) && it.userId == user.id })
        }
    }

    @Test
    fun `isPasswordStored - Read the passwords under the account lock`() = runTest {
        val kept = stored(UUID.randomUUID(), hash = 1)
        coEvery { passwordRepository.findByUserId(user.id) } returns listOf(kept)

        assertTrue(manager.isPasswordStored(user, kept.id!!))
        assertFalse(manager.isPasswordStored(user, UUID.randomUUID()))
        coVerifyOrder {
            objectLockRepository.lock(LockKey.User(user.id).stripe)
            passwordRepository.findByUserId(user.id)
        }
    }

    @Test
    fun `hasPassword - Count an expired password only where asked to`() = runTest {
        coEvery { passwordRepository.findByUserId(user.id) } returns
            listOf(stored(UUID.randomUUID(), hash = 1, expirationDate = now().minusDays(1)))

        assertFalse(manager.hasPassword(user))
        assertTrue(manager.hasPassword(user, includesExpired = true))
    }

    private companion object {
        const val MISSING = "flow.password.reset.missing_password"
        const val COMPOSED = "cr\u00E8me br\u00FBl\u00E9e au caf\u00E9"
        const val DECOMPOSED = "cre\u0300me bru\u0302le\u0301e au cafe\u0301"
    }
}
