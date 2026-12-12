package com.sympauthy.business.mfa

import com.sympauthy.business.audit.AuditAuthFactor
import com.sympauthy.business.audit.AuditCause
import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.grant.GrantManager
import com.sympauthy.business.sharedsignals.CredentialType
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserStatus
import com.sympauthy.config.mfa.EnabledMfaConfig
import com.sympauthy.config.mfa.PasskeyConfig
import com.sympauthy.data.lock.ObjectLockRepository
import com.sympauthy.data.mfa.PasskeyEntity
import com.sympauthy.data.mfa.PasskeyRepository
import com.sympauthy.platform.lock.HeldStripes
import com.sympauthy.platform.lock.LockKey
import com.sympauthy.platform.lock.LockManager
import com.sympauthy.platform.telemetry.LockMetrics
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.slot
import io.opentelemetry.api.OpenTelemetry
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class PasskeyManagerTest {

    @MockK
    lateinit var passkeyRepository: PasskeyRepository

    @MockK
    lateinit var grantManager: GrantManager

    @MockK(relaxed = true)
    lateinit var auditManager: AuditManager

    private val objectLockRepository = mockk<ObjectLockRepository>(relaxed = true)

    private val lockManager = LockManager(objectLockRepository, HeldStripes(), LockMetrics(OpenTelemetry.noop()))

    private val rpId = "example.com"
    private val origin = "https://auth.example.com"
    private val challenge = ByteArray(32) { it.toByte() }
    private val ceremony = PasskeyCeremony(challenge = challenge, origins = setOf(origin))

    private val user = User(
        id = UUID.randomUUID(),
        status = UserStatus.ENABLED,
        creationDate = LocalDateTime.now(),
        sessionId = null
    )

    private val manager by lazy { managerWith(passkey = PasskeyConfig(rpId = rpId)) }

    private fun managerWith(passkey: PasskeyConfig?) = PasskeyManager(
        passkeyRepository = passkeyRepository,
        passkeyMapper = PasskeyMapper(),
        grantManager = grantManager,
        auditManager = auditManager,
        lockManager = lockManager,
        uncheckedMfaConfig = EnabledMfaConfig(totp = false, passkey = passkey, required = false)
    )

    /** Stub the repository to save whatever it is handed, giving it an id. */
    private fun savingAnything() {
        val saved = slot<PasskeyEntity>()
        coEvery { passkeyRepository.save(capture(saved)) } answers {
            saved.captured.apply { id = UUID.randomUUID() }
        }
    }

    /** Register a passkey of [user] with [emulator], and answer it. */
    private suspend fun registered(emulator: PasskeyEmulator): Passkey {
        savingAnything()
        val registration = emulator.register(rpId, manager.userHandleOf(user.id), challenge)
        return manager.register(user, ceremony, registration)!!
    }

    @Test
    fun `register - Registers a passkey created for the domain from an accepted origin, and records it`() = runTest {
        val passkey = registered(PasskeyEmulator(origin))

        assertEquals(user.id, passkey.userId)
        assertEquals(PasskeyAttachment.PLATFORM, passkey.attachment)
        coVerify {
            auditManager.recordMfaFactorEnabled(user.id, AuditAuthFactor.WEBAUTHN, CredentialType.FIDO2_PLATFORM)
        }
    }

    @Test
    fun `register - Records nothing for a passkey of an account a sign-up is still creating`() = runTest {
        savingAnything()
        val signingUp = user.copy(sessionId = UUID.randomUUID())
        val registration = PasskeyEmulator(origin).register(rpId, manager.userHandleOf(user.id), challenge)

        assertNotNull(manager.register(signingUp, ceremony, registration))

        coVerify(exactly = 0) { auditManager.recordMfaFactorEnabled(any(), any(), any()) }
    }

    @Test
    fun `register - Refuses a passkey created for another domain`() = runTest {
        val registration = PasskeyEmulator("https://auth.other.com")
            .register("other.com", manager.userHandleOf(user.id), challenge)

        assertNull(manager.register(user, ceremony, registration))
        coVerify(exactly = 0) { passkeyRepository.save(any()) }
    }

    @Test
    fun `register - Refuses a passkey created from an origin outside the flow`() = runTest {
        val registration = PasskeyEmulator("https://evil.example.com")
            .register(rpId, manager.userHandleOf(user.id), challenge)

        assertNull(manager.register(user, ceremony, registration))
    }

    @Test
    fun `register - Refuses a passkey created without user verification`() = runTest {
        val registration = PasskeyEmulator(origin)
            .register(rpId, manager.userHandleOf(user.id), challenge, userVerified = false)

        assertNull(manager.register(user, ceremony, registration))
    }

    @Test
    fun `register - Refuses a passkey created for another challenge`() = runTest {
        val registration = PasskeyEmulator(origin).register(rpId, manager.userHandleOf(user.id), ByteArray(32))

        assertNull(manager.register(user, ceremony, registration))
    }

    @Test
    fun `register - Throws while passkeys are disabled`() = runTest {
        val registration = PasskeyEmulator(origin).register(rpId, manager.userHandleOf(user.id), challenge)

        val exception = assertThrows<BusinessException> {
            managerWith(passkey = null).register(user, ceremony, registration)
        }

        assertEquals("passkey.disabled", exception.detailsId)
    }

    @Test
    fun `verifyAssertion - Accepts a signature the passkey made, its counter unchecked`() = runTest {
        val emulator = PasskeyEmulator(origin)
        val passkey = registered(emulator)
        val next = PasskeyCeremony(challenge = ByteArray(32) { 7 }, origins = setOf(origin))

        assertTrue(manager.verifyAssertion(passkey, next, emulator.sign(rpId, passkey.credentialId, next.challenge)))
        assertTrue(manager.verifyAssertion(passkey, next, emulator.sign(rpId, passkey.credentialId, next.challenge)))
    }

    @Test
    fun `verifyAssertion - Refuses a signature over another challenge`() = runTest {
        val emulator = PasskeyEmulator(origin)
        val passkey = registered(emulator)

        val assertion = emulator.sign(rpId, passkey.credentialId, ByteArray(32))

        assertFalse(manager.verifyAssertion(passkey, ceremony, assertion))
    }

    @Test
    fun `verifyAssertion - Refuses an assertion made without user verification`() = runTest {
        val emulator = PasskeyEmulator(origin)
        val passkey = registered(emulator)

        val assertion = emulator.sign(rpId, passkey.credentialId, challenge, userVerified = false)

        assertFalse(manager.verifyAssertion(passkey, ceremony, assertion))
    }

    @Test
    fun `verifyAssertion - Accepts a signature made again over the same flags, so the refusal above is the flag`() =
        runTest {
            val emulator = PasskeyEmulator(origin)
            val passkey = registered(emulator)
            val assertion = emulator.sign(rpId, passkey.credentialId, challenge, resigned = true)

            assertTrue(manager.verifyAssertion(passkey, ceremony, assertion))
        }

    @Test
    fun `verifyAssertion - Refuses a passkey used from an origin outside the flow`() = runTest {
        val emulator = PasskeyEmulator(origin)
        val passkey = registered(emulator)
        val other = PasskeyCeremony(challenge = challenge, origins = setOf("https://elsewhere.example.com"))

        assertFalse(manager.verifyAssertion(passkey, other, emulator.sign(rpId, passkey.credentialId, challenge)))
    }

    @Test
    fun `verifyAssertion - Refuses an assertion naming another user`() = runTest {
        val emulator = PasskeyEmulator(origin)
        val passkey = registered(emulator)
        val assertion = emulator.sign(rpId, passkey.credentialId, challenge)
        val renamed = PasskeyAssertion(
            credentialId = assertion.credentialId,
            clientDataJson = assertion.clientDataJson,
            authenticatorData = assertion.authenticatorData,
            signature = assertion.signature,
            userHandle = manager.userHandleOf(UUID.randomUUID())
        )

        assertFalse(manager.verifyAssertion(passkey, ceremony, renamed))
    }

    @Test
    fun `verifyAssertion - Refuses a signature of another passkey`() = runTest {
        val passkey = registered(PasskeyEmulator(origin))
        val other = PasskeyEmulator(origin)
        val otherPasskey = registered(other)

        val assertion = other.sign(rpId, otherPasskey.credentialId, challenge)
        val forged = PasskeyAssertion(
            credentialId = passkey.credentialId,
            clientDataJson = assertion.clientDataJson,
            authenticatorData = assertion.authenticatorData,
            signature = assertion.signature,
            userHandle = assertion.userHandle
        )

        assertFalse(manager.verifyAssertion(passkey, ceremony, forged))
    }

    @Test
    fun `deletePasskey - Removes it, revokes the grants it opened, then records it`() = runTest {
        val passkey = Passkey(
            id = UUID.randomUUID(),
            userId = user.id,
            credentialId = ByteArray(16),
            attestedCredentialData = ByteArray(64),
            attachment = PasskeyAttachment.CROSS_PLATFORM,
            creationDate = LocalDateTime.now()
        )
        val adminId = UUID.randomUUID()
        coEvery { passkeyRepository.deleteById(passkey.id) } returns 1
        coEvery { grantManager.revokeGrantsByPasskey(user.id, passkey.id, any(), adminId) } returns 2

        manager.deletePasskey(passkey, AuditCause.Administrator(adminId))

        coVerifyOrder {
            objectLockRepository.lock(LockKey.User(user.id).stripe)
            passkeyRepository.deleteById(passkey.id)
            grantManager.revokeGrantsByPasskey(user.id, passkey.id, any(), adminId)
            auditManager.recordMfaFactorDisabled(
                user.id, AuditCause.Administrator(adminId), AuditAuthFactor.WEBAUTHN, CredentialType.FIDO2_ROAMING
            )
        }
    }
}
