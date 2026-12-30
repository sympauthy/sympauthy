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
import org.junit.jupiter.api.Assertions.assertNull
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

    private val user by lazy { mockk<User> { every { id } returns userId } }

    private val audience = mockk<Audience> { every { id } returns AUDIENCE }

    private val subject = generatedClaim(OpenIdConnectClaimId.SUB)
    private val updatedAt = generatedClaim(OpenIdConnectClaimId.UPDATED_AT)
    private val email = personalClaim("email")
    private val tier = personalClaim("tier", audienceId = AUDIENCE)
    private val billingNote = personalClaim("billing_note", audienceId = OTHER_AUDIENCE)

    private val latest = LocalDateTime.of(2026, 1, 2, 3, 4, 5)

    @Test
    fun `computeValuesReadableByClient - Leave out a generated claim whose client read door is shut`() = runTest {
        every { claimManager.listEnabledClaims() } returns listOf(subject, updatedAt)
        val doors = clientDoorsOpenTo(subject)

        // The repository is left unstubbed: reaching the assertion is proof `updated_at` was not computed.
        val result = manager.computeValuesReadableByClient(user, audience, doors)

        assertEquals(mapOf<String, Any?>(OpenIdConnectClaimId.SUB to userId.toString()), result)
    }

    @Test
    fun `computeValuesReadableByClient - Date updated_at by the claims the client may read alone`() = runTest {
        every { claimManager.listEnabledClaims() } returns listOf(subject, updatedAt, email, tier, billingNote)
        val doors = clientDoorsOpenTo(subject, updatedAt, email, billingNote)
        coEvery {
            collectedClaimRepository.findMaxCollectionDateByUserIdAndClaimInList(
                userId,
                listOf(OpenIdConnectClaimId.SUB, OpenIdConnectClaimId.UPDATED_AT, "email")
            )
        } returns latest

        val result = manager.computeValuesReadableByClient(user, audience, doors)

        assertEquals(latest.toEpochSecond(ZoneOffset.UTC), result[OpenIdConnectClaimId.UPDATED_AT])
    }

    @Test
    fun `computeValuesReadableByPerson - Date updated_at by the claims the person may read alone`() = runTest {
        every { claimManager.listEnabledClaims() } returns listOf(subject, updatedAt, email, tier, billingNote)
        val doors = personDoorsOpenTo(subject, updatedAt, tier, billingNote)
        coEvery {
            collectedClaimRepository.findMaxCollectionDateByUserIdAndClaimInList(
                userId,
                listOf(OpenIdConnectClaimId.SUB, OpenIdConnectClaimId.UPDATED_AT, "tier")
            )
        } returns latest

        val result = manager.computeValuesReadableByPerson(user, audience, doors)

        assertEquals(latest.toEpochSecond(ZoneOffset.UTC), result[OpenIdConnectClaimId.UPDATED_AT])
    }

    @Test
    fun `computeUpdatedAtReadableByPerson - Date it by the claims the person may read alone`() = runTest {
        every { claimManager.listEnabledClaims() } returns listOf(subject, updatedAt, email, tier, billingNote)
        val doors = personDoorsOpenTo(updatedAt, email, billingNote)
        coEvery {
            collectedClaimRepository.findMaxCollectionDateByUserIdAndClaimInList(
                userId,
                listOf(OpenIdConnectClaimId.UPDATED_AT, "email")
            )
        } returns latest

        val result = manager.computeUpdatedAtReadableByPerson(userId, audience, doors)

        assertEquals(latest.toEpochSecond(ZoneOffset.UTC), result)
    }

    @Test
    fun `computeUpdatedAtReadableByPerson - Answer null where the person read door of updated_at is shut`() =
        runTest {
            every { claimManager.listEnabledClaims() } returns listOf(subject, updatedAt, email)
            val doors = personDoorsOpenTo(subject, email)

            // The repository is left unstubbed: reaching the assertion is proof nothing was dated.
            val result = manager.computeUpdatedAtReadableByPerson(userId, audience, doors)

            assertNull(result)
        }

    /** Client read doors open to the [openClaims], and shut to every other. */
    private fun clientDoorsOpenTo(vararg openClaims: EnabledClaim) = mockk<ClaimAclTokenDoors> {
        every { canBeReadByClient(any()) } answers { firstArg<EnabledClaim>() in openClaims }
    }

    /** Person read doors open to the [openClaims], and shut to every other. */
    private fun personDoorsOpenTo(vararg openClaims: EnabledClaim) = mockk<ClaimAclTokenDoors> {
        every { canBeReadByPerson(any()) } answers { firstArg<EnabledClaim>() in openClaims }
    }

    private fun generatedClaim(claimId: String): EnabledClaim = GeneratedClaim(
        id = claimId,
        verifiedId = null,
        dataType = ClaimDataType.STRING,
        group = null,
        publishedIn = emptySet(),
        acl = ClaimAcl.SHUT
    )

    private fun personalClaim(claimId: String, audienceId: String? = null): EnabledClaim = PersonalClaim(
        id = claimId,
        verifiedId = null,
        dataType = ClaimDataType.STRING,
        group = null,
        required = false,
        allowedValues = null,
        audienceId = audienceId,
        publishedIn = emptySet(),
        publishedInWhenRequested = emptySet(),
        acl = ClaimAcl.SHUT
    )

    companion object {
        private const val AUDIENCE = "default"
        private const val OTHER_AUDIENCE = "billing"
    }
}
