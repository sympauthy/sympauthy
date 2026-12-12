package com.sympauthy.business.mfa

import com.sympauthy.business.claim.ClaimManager
import com.sympauthy.business.claim.CollectedClaim
import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.claim.EnabledClaim
import com.sympauthy.business.user.User
import com.sympauthy.config.auth.EnabledAuthConfig
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.util.*

@ExtendWith(MockKExtension::class)
class MfaAccountLabelResolverTest {

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var collectedClaimManager: CollectedClaimManager

    @MockK
    lateinit var uncheckedAuthConfig: EnabledAuthConfig

    @InjectMockKs
    lateinit var resolver: MfaAccountLabelResolver

    private val userId = UUID.randomUUID()
    private val user = mockk<User> { every { id } returns userId }

    @Test
    fun `resolveIssuer - Names this server by the host of its issuer`() {
        every { uncheckedAuthConfig.issuer } returns "https://auth.example.com/base"

        assertEquals("auth.example.com", resolver.resolveIssuer())
    }

    @Test
    fun `resolveAccount - Uses the first configured identifier claim regardless of collected order`() = runTest {
        // Config order (username before email) must win over collection/DB order (email first).
        val account = accountLabelFor(
            // The second configured claim is never reached, so nothing is read off it.
            identifierClaims = listOf(claim("preferred_username"), mockk()),
            collected = listOf(
                collectedClaim("email"),
                collectedClaim("preferred_username", "alice")
            )
        )
        assertEquals("alice", account)
    }

    @Test
    fun `resolveAccount - Falls back to the next identifier claim when the first is not collected`() = runTest {
        val account = accountLabelFor(
            identifierClaims = listOf(claim("preferred_username"), claim("email")),
            collected = listOf(collectedClaim("email", "alice@example.com"))
        )
        assertEquals("alice@example.com", account)
    }

    @Test
    fun `resolveAccount - Skips an identifier claim whose collected value is null`() = runTest {
        val account = accountLabelFor(
            identifierClaims = listOf(claim("preferred_username"), claim("email")),
            collected = listOf(
                collectedClaim("preferred_username", null),
                collectedClaim("email", "alice@example.com")
            )
        )
        assertEquals("alice@example.com", account)
    }

    @Test
    fun `resolveAccount - Falls back to the user id when no identifier claim is collected`() = runTest {
        val account = accountLabelFor(
            // Nothing is collected, so no configured claim is ever compared against one.
            identifierClaims = listOf(mockk()),
            collected = emptyList()
        )
        assertEquals(userId.toString(), account)
    }

    @Test
    fun `resolveAccount - Falls back to the user id when no identifier claim is configured`() = runTest {
        val account = accountLabelFor(
            identifierClaims = emptyList(),
            // Nothing is configured, so the collected claim is never looked at.
            collected = listOf(mockk())
        )
        assertEquals(userId.toString(), account)
    }

    private suspend fun accountLabelFor(
        identifierClaims: List<EnabledClaim>,
        collected: List<CollectedClaim>
    ): String {
        coEvery { collectedClaimManager.findIdentifierByUserId(userId) } returns collected
        every { claimManager.listIdentifierClaims() } returns identifierClaims
        return resolver.resolveAccount(user)
    }

    private fun claim(id: String): EnabledClaim = mockk {
        every { this@mockk.id } returns id
    }

    /** A collected claim the lookup matches on; only the one it matches is read for its value. */
    private fun collectedClaim(claimId: String): CollectedClaim {
        val claim = claim(claimId)
        return mockk {
            every { this@mockk.claim } returns claim
        }
    }

    private fun collectedClaim(claimId: String, collectedValue: Any?): CollectedClaim =
        collectedClaim(claimId).also { every { it.value } returns collectedValue }
}
