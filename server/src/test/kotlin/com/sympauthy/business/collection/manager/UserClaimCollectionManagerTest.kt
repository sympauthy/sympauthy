package com.sympauthy.business.collection.manager

import com.sympauthy.api.util.criteriaOf
import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.claim.manager.CollectedClaimManager
import com.sympauthy.business.claim.manager.GeneratedClaimsManager
import com.sympauthy.business.claim.model.ApplicationClaim
import com.sympauthy.business.claim.model.ClaimAcl
import com.sympauthy.business.claim.model.ClaimDataType
import com.sympauthy.business.claim.model.ClaimGroup
import com.sympauthy.business.claim.model.ClaimKind
import com.sympauthy.business.claim.model.ClaimPublicationPlace
import com.sympauthy.business.claim.model.CollectedClaim
import com.sympauthy.business.claim.model.DeclaredClaimGroup
import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.claim.model.GeneratedClaim
import com.sympauthy.business.claim.model.OpenIdConnectClaimId
import com.sympauthy.business.claim.model.PersonalClaim
import com.sympauthy.business.claim.model.StandardClaimGroup
import com.sympauthy.business.collection.manager.UserClaimCollectionManager.CollectedUserClaim
import com.sympauthy.business.collection.manager.UserClaimCollectionManager.GeneratedUserClaim
import com.sympauthy.business.collection.model.PageParams
import com.sympauthy.business.user.model.User
import com.sympauthy.config.model.EnabledAuthConfig
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class UserClaimCollectionManagerTest {

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var collectedClaimManager: CollectedClaimManager

    @MockK
    lateinit var generatedClaimsManager: GeneratedClaimsManager

    private val userId: UUID = UUID.randomUUID()

    private val user = mockk<User> { every { id } returns userId }

    private val acl = ClaimAcl(
        collectedInFlow = null,
        readableByPerson = null,
        writableByPerson = null,
        readableByClient = null,
        writableByClient = null
    )

    private fun claim(
        id: String,
        verifiedId: String? = null,
        required: Boolean = false,
        generated: Boolean = false,
        kind: ClaimKind? = ClaimKind.PERSONAL,
        group: ClaimGroup? = null
    ): EnabledClaim = when {
        generated -> GeneratedClaim(
            id = id,
            verifiedId = verifiedId,
            dataType = ClaimDataType.STRING,
            group = group,
            publishedIn = ClaimPublicationPlace.entries.toSet(),
            acl = acl
        )
        kind == ClaimKind.APPLICATION -> ApplicationClaim(
            id = id,
            verifiedId = verifiedId,
            dataType = ClaimDataType.STRING,
            group = group,
            required = required,
            allowedValues = null,
            publishedIn = ClaimPublicationPlace.entries.toSet(),
            publishedInWhenRequested = emptySet(),
            acl = acl
        )
        else -> PersonalClaim(
            id = id,
            verifiedId = verifiedId,
            dataType = ClaimDataType.STRING,
            group = group,
            required = required,
            allowedValues = null,
            publishedIn = ClaimPublicationPlace.entries.toSet(),
            publishedInWhenRequested = emptySet(),
            acl = acl
        )
    }

    private val emailClaim = claim(OpenIdConnectClaimId.EMAIL, verifiedId = "email_verified", required = true)
    private val emailVerifiedClaim = claim("email_verified")
    private val nameClaim = claim(OpenIdConnectClaimId.NAME)
    private val customClaim = claim("custom_field")
    private val loyaltyTierClaim = claim("loyalty_tier", kind = ClaimKind.APPLICATION)
    private val addressLineClaim = claim("address_line", group = StandardClaimGroup.ADDRESS)
    private val subClaim = claim(OpenIdConnectClaimId.SUB, generated = true, kind = null)

    private fun collected(claim: EnabledClaim, value: Any? = "value", verificationDate: LocalDateTime? = null) =
        CollectedClaim(
            userId = userId,
            claim = claim,
            value = value,
            verified = verificationDate != null,
            collectionDate = LocalDateTime.of(2025, 1, 1, 0, 0),
            verificationDate = verificationDate
        )

    private fun manager() = UserClaimCollectionManager(
        claimManager = claimManager,
        collectedClaimManager = collectedClaimManager,
        generatedClaimsManager = generatedClaimsManager,
        uncheckedAuthConfig = EnabledAuthConfig(
            issuer = "test",
            token = mockk(),
            authorizationCode = mockk(),
            interactiveFlow = mockk(),
            grant = mockk(),
            identifierClaims = listOf(OpenIdConnectClaimId.EMAIL),
            userMergingEnabled = false,
            byPassword = mockk()
        )
    )

    private fun enabledClaims(vararg claims: EnabledClaim, collected: List<CollectedClaim> = emptyList()) {
        every { claimManager.listEnabledClaims() } returns claims.toList()
        coEvery { collectedClaimManager.findByUserIdAndClaims(userId, any()) } returns collected
        coEvery { generatedClaimsManager.computeValues(user) } returns emptyMap()
    }

    private suspend fun listUserClaims(
        vararg filters: Pair<String, String>,
        query: String? = null,
        pageParams: PageParams = PageParams(page = 0, size = 20)
    ) = manager().let { manager ->
        manager.listUserClaims(user, manager.capabilities().criteriaOf(*filters, query = query), pageParams)
    }

    @Test
    fun `listUserClaims - List every enabled claim when the criteria name nothing`() = runTest {
        enabledClaims(emailClaim, nameClaim)

        val result = listUserClaims()

        assertEquals(listOf(emailClaim, nameClaim), result.items.map { it.claim })
    }

    @Test
    fun `listUserClaims - Leave out the claim carrying whether another was verified`() = runTest {
        enabledClaims(emailClaim, emailVerifiedClaim, nameClaim)

        val result = listUserClaims()

        assertEquals(listOf(emailClaim, nameClaim), result.items.map { it.claim })
    }

    @Test
    fun `listUserClaims - Keep the claim the identifier names`() = runTest {
        enabledClaims(emailClaim, nameClaim)

        val result = listUserClaims("claim_id" to nameClaim.id)

        assertEquals(listOf(nameClaim), result.items.map { it.claim })
    }

    @Test
    fun `listUserClaims - Keep the claims a user is identified by`() = runTest {
        enabledClaims(emailClaim, nameClaim)

        val result = listUserClaims("identifier" to "true")

        assertEquals(listOf(emailClaim), result.items.map { it.claim })
        assertTrue(result.items.single().identifier)
    }

    @Test
    fun `listUserClaims - Keep the claims the end-user must provide`() = runTest {
        enabledClaims(emailClaim, nameClaim)

        val result = listUserClaims("required" to "true")

        assertEquals(listOf(emailClaim), result.items.map { it.claim })
    }

    @Test
    fun `listUserClaims - Keep the claims of the origin the criterion names`() = runTest {
        enabledClaims(nameClaim, customClaim)

        val result = listUserClaims("origin" to "custom")

        assertEquals(listOf(customClaim), result.items.map { it.claim })
    }

    @Test
    fun `listUserClaims - Keep the claims of the kind the criterion names`() = runTest {
        enabledClaims(nameClaim, loyaltyTierClaim)

        val result = listUserClaims("kind" to "application")

        assertEquals(listOf(loyaltyTierClaim), result.items.map { it.claim })
    }

    @Test
    fun `listUserClaims - Keep the claims this server answers for itself, which are of neither kind`() = runTest {
        enabledClaims(nameClaim, subClaim)

        val result = listUserClaims("kind.is_null" to "true")

        assertEquals(listOf(subClaim), result.items.map { it.claim })
    }

    @Test
    fun `listUserClaims - Keep the claims of the group the criterion names`() = runTest {
        enabledClaims(nameClaim, addressLineClaim)

        val result = listUserClaims("group" to "address")

        assertEquals(listOf(addressLineClaim), result.items.map { it.claim })
    }

    @Test
    fun `listUserClaims - Keep the claims of a group the configuration declares`() = runTest {
        val employeeIdClaim = claim("employee_id", group = DeclaredClaimGroup("employment"))
        enabledClaims(nameClaim, employeeIdClaim)

        val result = listUserClaims("group" to "employment")

        assertEquals(listOf(employeeIdClaim), result.items.map { it.claim })
    }

    @Test
    fun `listUserClaims - Keep the claims a value was collected for`() = runTest {
        enabledClaims(nameClaim, customClaim, collected = listOf(collected(nameClaim)))

        val result = listUserClaims("collected" to "true")

        assertEquals(listOf(nameClaim), result.items.map { it.claim })
    }

    @Test
    fun `listUserClaims - Keep the claims nothing was collected for`() = runTest {
        enabledClaims(nameClaim, customClaim, collected = listOf(collected(nameClaim)))

        val result = listUserClaims("collected" to "false")

        assertEquals(listOf(customClaim), result.items.map { it.claim })
    }

    @Test
    fun `listUserClaims - Keep the claims this server verified`() = runTest {
        val verifiedAt = LocalDateTime.of(2025, 6, 1, 0, 0)
        enabledClaims(
            nameClaim, customClaim,
            collected = listOf(collected(nameClaim, verificationDate = verifiedAt), collected(customClaim))
        )

        val result = listUserClaims("verified" to "true")

        assertEquals(listOf(nameClaim), result.items.map { it.claim })
    }

    @Test
    fun `listUserClaims - Answer a collected claim with what was collected`() = runTest {
        val collectedName = collected(nameClaim)
        enabledClaims(nameClaim, customClaim, collected = listOf(collectedName))

        val result = listUserClaims()

        assertEquals(collectedName, (result.items.first { it.claim == nameClaim } as CollectedUserClaim).collectedClaim)
        assertNull((result.items.first { it.claim == customClaim } as CollectedUserClaim).collectedClaim)
    }

    @Test
    fun `listUserClaims - Answer a generated claim with the value computed for the user`() = runTest {
        every { claimManager.listEnabledClaims() } returns listOf(subClaim)
        coEvery { collectedClaimManager.findByUserIdAndClaims(userId, any()) } returns emptyList()
        coEvery { generatedClaimsManager.computeValues(user) } returns mapOf(subClaim.id to "$userId")

        val result = listUserClaims()

        assertEquals("$userId", (result.items.single() as GeneratedUserClaim).value)
    }

    @Test
    fun `listUserClaims - Order by claim identifier before slicing`() = runTest {
        // Handed name-first, the first page of one still holds the claim the order puts first.
        enabledClaims(nameClaim, customClaim)

        val result = listUserClaims(pageParams = PageParams(page = 0, size = 1))

        assertEquals(listOf(customClaim), result.items.map { it.claim })
    }

    @Test
    fun `listUserClaims - Return the page the parameters name, out of everything the criteria kept`() = runTest {
        enabledClaims(nameClaim, customClaim, subClaim)

        val result = listUserClaims(pageParams = PageParams(page = 1, size = 2))

        assertEquals(listOf(subClaim), result.items.map { it.claim })
        assertEquals(1, result.page)
        assertEquals(2, result.size)
        assertEquals(3, result.total)
    }

    @Test
    fun `listUserClaims - Keep the claims a free text search matches against the value`() = runTest {
        enabledClaims(nameClaim, customClaim, collected = listOf(collected(nameClaim, value = "Ariane")))

        val result = listUserClaims(query = "aria")

        assertEquals(listOf(nameClaim), result.items.map { it.claim })
    }
}
