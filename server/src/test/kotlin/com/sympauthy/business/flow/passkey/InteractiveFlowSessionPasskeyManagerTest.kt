package com.sympauthy.business.flow.passkey

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.AuthorizationFlowManager
import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.mfa.MfaAccountLabelResolver
import com.sympauthy.business.mfa.Passkey
import com.sympauthy.business.mfa.PasskeyAssertion
import com.sympauthy.business.mfa.PasskeyCeremony
import com.sympauthy.business.mfa.PasskeyManager
import com.sympauthy.business.mfa.PasskeyRegistration
import com.sympauthy.business.user.User
import com.sympauthy.config.mfa.PasskeyConfig
import com.sympauthy.data.flow.InteractiveFlowSessionPasskeyChallengeEntity
import com.sympauthy.data.flow.InteractiveFlowSessionPasskeyChallengeRepository
import com.sympauthy.platform.random.RandomGenerator
import io.micronaut.data.exceptions.EntityExistsException
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class InteractiveFlowSessionPasskeyManagerTest {

    @MockK
    lateinit var challengeRepository: InteractiveFlowSessionPasskeyChallengeRepository

    @MockK
    lateinit var passkeyManager: PasskeyManager

    @MockK
    lateinit var authorizationFlowManager: AuthorizationFlowManager

    @MockK
    lateinit var labelResolver: MfaAccountLabelResolver

    @MockK
    lateinit var randomGenerator: RandomGenerator

    @InjectMockKs
    lateinit var manager: InteractiveFlowSessionPasskeyManager

    private val sessionId = UUID.randomUUID()
    private val session = mockk<OnGoingInteractiveFlowSession> {
        every { id } returns sessionId
        every { flowId } returns "web"
    }
    private val issued = ByteArray(32) { 1 }

    private val passkey = Passkey(
        id = UUID.randomUUID(),
        userId = UUID.randomUUID(),
        credentialId = byteArrayOf(9),
        attestedCredentialData = ByteArray(64),
        attachment = null,
        creationDate = LocalDateTime.now()
    )

    private val assertion = mockk<PasskeyAssertion>()

    private fun challengeOf(challenge: ByteArray) =
        InteractiveFlowSessionPasskeyChallengeEntity(sessionId, challenge, LocalDateTime.now())

    /** The session issued [issued], from a flow whose pages are served from two origins. */
    private fun issuedFromTwoOrigins() {
        coEvery { challengeRepository.findBySessionId(sessionId) } returns challengeOf(issued)
        every { authorizationFlowManager.findInteractiveFlowById("web") } returns mockk<InteractiveFlow> {
            every { pageUris } returns setOf(
                URI.create("https://pages.example.com/sign-in"),
                URI.create("https://pages.example.com/mfa/passkey"),
                URI.create("http://localhost:3000/error")
            )
        }
    }

    @Test
    fun `getRequestOptions - Answers the challenge the session already issued, on every call`() = runTest {
        every { passkeyManager.passkeyConfigOrNull } returns PasskeyConfig(rpId = "example.com")
        coEvery { challengeRepository.findBySessionId(sessionId) } returns challengeOf(issued)

        val first = manager.getRequestOptions(session, null)
        val second = manager.getRequestOptions(session, listOf(passkey))

        assertArrayEquals(issued, first.challenge)
        assertArrayEquals(issued, second.challenge)
        assertEquals("example.com", first.rpId)
        assertNull(first.allowedCredentialIds, "a sign-in asks for any passkey the browser holds")
        assertArrayEquals(passkey.credentialId, second.allowedCredentialIds!!.single())
        coVerify(exactly = 0) { challengeRepository.save(any()) }
    }

    @Test
    fun `getRequestOptions - Issues a challenge where the session has none`() = runTest {
        every { passkeyManager.passkeyConfigOrNull } returns PasskeyConfig(rpId = "example.com")
        coEvery { challengeRepository.findBySessionId(sessionId) } returns null
        every { randomGenerator.generate(32) } returns issued
        val saved = slot<InteractiveFlowSessionPasskeyChallengeEntity>()
        coEvery { challengeRepository.save(capture(saved)) } answers { saved.captured }

        val options = manager.getRequestOptions(session, null)

        assertArrayEquals(issued, options.challenge)
        assertEquals(sessionId, saved.captured.sessionId)
    }

    @Test
    fun `getRequestOptions - Answers the challenge another request of the session issued first`() = runTest {
        every { passkeyManager.passkeyConfigOrNull } returns PasskeyConfig(rpId = "example.com")
        val first = ByteArray(32) { 2 }
        coEvery { challengeRepository.findBySessionId(sessionId) } returnsMany listOf(null, challengeOf(first))
        every { randomGenerator.generate(32) } returns issued
        coEvery { challengeRepository.save(any()) } throws RuntimeException(EntityExistsException("taken"))

        assertArrayEquals(first, manager.getRequestOptions(session, null).challenge)
    }

    @Test
    fun `register - Consumes the challenge once the passkey is registered`() = runTest {
        val user = mockk<User>()
        val registration = mockk<PasskeyRegistration>()
        issuedFromTwoOrigins()
        coEvery { passkeyManager.register(user, any(), registration) } returns passkey
        coEvery { challengeRepository.deleteBySessionIdAndChallenge(sessionId, issued) } returns 1

        assertSame(passkey, manager.register(session, user, registration))
    }

    @Test
    fun `register - Refuses a registration whose challenge another ceremony consumed first`() = runTest {
        val user = mockk<User>()
        val registration = mockk<PasskeyRegistration>()
        issuedFromTwoOrigins()
        coEvery { passkeyManager.register(user, any(), registration) } returns passkey
        coEvery { challengeRepository.deleteBySessionIdAndChallenge(sessionId, issued) } returns 0

        val exception = assertThrows<BusinessException> { manager.register(session, user, registration) }

        assertEquals("flow.passkey.enrollment.invalid", exception.detailsId)
        assertTrue(exception.recoverable)
    }

    @Test
    fun `register - Keeps the challenge where the registration does not verify`() = runTest {
        val user = mockk<User>()
        val registration = mockk<PasskeyRegistration>()
        issuedFromTwoOrigins()
        coEvery { passkeyManager.register(user, any(), registration) } returns null

        assertNull(manager.register(session, user, registration))

        coVerify(exactly = 0) { challengeRepository.deleteBySessionIdAndChallenge(any(), any()) }
    }

    @Test
    fun `verifyAssertion - Verifies against the challenge issued, from the origins of the pages of the flow`() =
        runTest {
            issuedFromTwoOrigins()
            val ceremony = slot<PasskeyCeremony>()
            every { passkeyManager.verifyAssertion(passkey, capture(ceremony), assertion) } returns true
            coEvery { challengeRepository.deleteBySessionIdAndChallenge(sessionId, issued) } returns 1

            assertTrue(manager.verifyAssertion(session, passkey, assertion))

            assertArrayEquals(issued, ceremony.captured.challenge)
            assertEquals(setOf("https://pages.example.com", "http://localhost:3000"), ceremony.captured.origins)
        }

    @Test
    fun `verifyAssertion - Refuses an assertion whose challenge another ceremony consumed first`() = runTest {
        issuedFromTwoOrigins()
        every { passkeyManager.verifyAssertion(passkey, any(), assertion) } returns true
        coEvery { challengeRepository.deleteBySessionIdAndChallenge(sessionId, issued) } returns 0

        assertFalse(manager.verifyAssertion(session, passkey, assertion))
    }

    @Test
    fun `verifyAssertion - Keeps the challenge where the assertion does not verify`() = runTest {
        issuedFromTwoOrigins()
        every { passkeyManager.verifyAssertion(passkey, any(), assertion) } returns false

        assertFalse(manager.verifyAssertion(session, passkey, assertion))

        coVerify(exactly = 0) { challengeRepository.deleteBySessionIdAndChallenge(any(), any()) }
    }

    @Test
    fun `verifyAssertion - Refuses an assertion where the session issued no challenge`() = runTest {
        coEvery { challengeRepository.findBySessionId(sessionId) } returns null

        assertFalse(manager.verifyAssertion(session, passkey, assertion))

        coVerify(exactly = 0) { passkeyManager.verifyAssertion(any(), any(), any()) }
    }

    @Test
    fun `checkEnabled - Refuses with flow passkey disabled while passkeys are not enabled`() {
        every { passkeyManager.enabled } returns false

        val exception = assertThrows<BusinessException> { manager.checkEnabled() }

        assertEquals("flow.passkey.disabled", exception.detailsId)
        assertTrue(exception.recoverable)
    }
}
