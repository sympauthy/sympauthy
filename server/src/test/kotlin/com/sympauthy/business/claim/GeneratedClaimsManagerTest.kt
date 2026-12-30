package com.sympauthy.business.claim

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.user.User
import com.sympauthy.data.claim.CollectedClaimRepository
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
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.*

@ExtendWith(MockKExtension::class)
class GeneratedClaimsManagerTest {

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var collectedClaimRepository: CollectedClaimRepository

    @InjectMockKs
    lateinit var manager: GeneratedClaimsManager

    private val userId: UUID = UUID.randomUUID()

    private val user = mockk<User> { every { id } returns userId }

    private val audience = mockk<Audience> { every { id } returns AUDIENCE }

    @Test
    fun `computeValuesReadableByClient - Leave out a generated claim whose client read door is shut`() = runTest {
        val subject = generatedClaim(OpenIdConnectClaimId.SUB)
        val updatedAt = generatedClaim(OpenIdConnectClaimId.UPDATED_AT)
        every { claimManager.listEnabledClaims() } returns listOf(subject, updatedAt)
        val doors = mockk<ClaimAclTokenDoors> {
            every { canBeReadByClient(subject) } returns true
            every { canBeReadByClient(updatedAt) } returns false
        }

        // The repository is left unstubbed: reaching the assertion is proof `updated_at` was not computed.
        val result = manager.computeValuesReadableByClient(user, audience, doors)

        assertEquals(mapOf<String, Any?>(OpenIdConnectClaimId.SUB to userId.toString()), result)
    }

    @Test
    fun `computeUpdatedAt - Date it by the claims the audience has alone`() = runTest {
        val unrestricted = claimOf("email", belongsToAudience = true)
        val restrictedHere = claimOf("tier", belongsToAudience = true)
        val restrictedElsewhere = claimOf("billing_note", belongsToAudience = false)
        every { claimManager.listEnabledClaims() } returns listOf(unrestricted, restrictedElsewhere, restrictedHere)
        val latest = LocalDateTime.of(2026, 1, 2, 3, 4, 5)
        coEvery {
            collectedClaimRepository.findMaxCollectionDateByUserIdAndClaimInList(userId, listOf("email", "tier"))
        } returns latest

        val result = manager.computeUpdatedAt(userId, audience)

        assertEquals(latest.toEpochSecond(ZoneOffset.UTC), result)
    }

    private fun generatedClaim(claimId: String): EnabledClaim = mockk {
        every { id } returns claimId
    }

    private fun claimOf(claimId: String, belongsToAudience: Boolean): EnabledClaim = mockk {
        every { id } returns claimId
        every { belongsToAudience(AUDIENCE) } returns belongsToAudience
    }

    companion object {
        private const val AUDIENCE = "default"
    }
}
