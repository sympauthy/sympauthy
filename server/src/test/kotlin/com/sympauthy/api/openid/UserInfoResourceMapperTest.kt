package com.sympauthy.api.openid

import com.sympauthy.business.authorization.RequestedClaims
import com.sympauthy.business.claim.ClaimAcl
import com.sympauthy.business.claim.ClaimAclExpression
import com.sympauthy.business.claim.ClaimDataType
import com.sympauthy.business.claim.ClaimDataType.EMAIL
import com.sympauthy.business.claim.ClaimDataType.JSON
import com.sympauthy.business.claim.ClaimDataType.NUMBER
import com.sympauthy.business.claim.ClaimDataType.STRING
import com.sympauthy.business.claim.ClaimGroup
import com.sympauthy.business.claim.ClaimPublicationPlace
import com.sympauthy.business.claim.CollectedClaim
import com.sympauthy.business.claim.EnabledClaim
import com.sympauthy.business.claim.GeneratedClaimsManager
import com.sympauthy.business.claim.OpenIdConnectClaimId
import com.sympauthy.business.claim.PersonalClaim
import com.sympauthy.business.claim.StandardClaimGroup
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class UserInfoResourceMapperTest {

    @MockK
    lateinit var generatedClaimsManager: GeneratedClaimsManager

    @InjectMockKs
    lateinit var mapper: UserInfoResourceMapper

    private val userId = UUID.randomUUID()

    private val emailClaim by lazy {
        claim(OpenIdConnectClaimId.EMAIL, EMAIL, verifiedId = OpenIdConnectClaimId.EMAIL_VERIFIED)
    }

    @Test
    fun `toResource - Answer the verified companion of a verified claim as true`() = runTest {
        stubGenerated()

        val resource = mapper.toResource(userId, listOf(collected(emailClaim, "ada@example.com", true)))

        assertEquals(true, resource.emailVerified)
    }

    @Test
    fun `toResource - Answer the verified companion of an unverified claim as false`() = runTest {
        // The id token claims false for the same account, and a client reading both is owed one shape.
        stubGenerated()

        val resource = mapper.toResource(userId, listOf(collected(emailClaim, "ada@example.com", null)))

        assertEquals(false, resource.emailVerified)
    }

    @Test
    fun `toResource - Answer no verified companion where the claim it answers for is absent`() = runTest {
        stubGenerated()

        val resource = mapper.toResource(userId, emptyList())

        assertNull(resource.emailVerified)
    }

    @Test
    fun `toResource - Carry a claim the deployment publishes here under its own identifier`() = runTest {
        stubGenerated()

        val resource = mapper.toResource(userId, listOf(collected(published("loyalty_tier"), "gold")))

        assertEquals(mapOf("loyalty_tier" to "gold"), resource.additionalClaims)
    }

    @Test
    fun `toResource - Carry no claim the deployment publishes elsewhere`() = runTest {
        stubGenerated()

        val resource = mapper.toResource(userId, listOf(collected(publishedElsewhere("loyalty_tier"), "gold")))

        assertEquals(emptyMap<String, Any>(), resource.additionalClaims)
    }

    @Test
    fun `toResource - Carry a claim the request named in a channel the deployment opened to one`() = runTest {
        stubGenerated()

        val resource = mapper.toResource(
            userId,
            listOf(collected(publishedHereOnRequest("loyalty_tier"), "gold")),
            requesting("loyalty_tier")
        )

        assertEquals(mapOf("loyalty_tier" to "gold"), resource.additionalClaims)
    }

    @Test
    fun `toResource - Carry no claim opened to a request that no request named`() = runTest {
        stubGenerated()

        val resource = mapper.toResource(userId, listOf(collected(publishedHereOnRequest("loyalty_tier"), "gold")))

        assertEquals(emptyMap<String, Any>(), resource.additionalClaims)
    }

    @Test
    fun `toResource - Carry no claim the request named in a channel the deployment opened to none`() = runTest {
        stubGenerated()

        val resource = mapper.toResource(
            userId,
            listOf(collected(publishedElsewhere("loyalty_tier"), "gold")),
            requesting("loyalty_tier")
        )

        assertEquals(emptyMap<String, Any>(), resource.additionalClaims)
    }

    @Test
    fun `toResource - Carry a standard claim the request named in a channel opened to one`() = runTest {
        stubGenerated()

        val claim = claim(
            OpenIdConnectClaimId.EMAIL, EMAIL,
            publishedIn = emptySet(),
            publishedInWhenRequested = setOf(ClaimPublicationPlace.USERINFO)
        )
        val resource = mapper.toResource(
            userId,
            listOf(collected(claim, "ada@example.com")),
            requesting(OpenIdConnectClaimId.EMAIL)
        )

        assertEquals("ada@example.com", resource.email)
    }

    @Test
    fun `toResource - Leave out a standard claim the deployment publishes elsewhere`() = runTest {
        stubGenerated()

        val claim = claim(OpenIdConnectClaimId.EMAIL, EMAIL, publishedIn = setOf(ClaimPublicationPlace.ID_TOKEN))
        val resource = mapper.toResource(userId, listOf(collected(claim, "ada@example.com")))

        assertNull(resource.email)
        assertEquals(emptyMap<String, Any>(), resource.additionalClaims)
    }

    @Test
    fun `toResource - Carry a standard claim under its declared property rather than beside it`() = runTest {
        stubGenerated()

        val resource = mapper.toResource(userId, listOf(collected(emailClaim, "ada@example.com", true)))

        assertEquals("ada@example.com", resource.email)
        assertEquals(emptyMap<String, Any>(), resource.additionalClaims)
    }

    @Test
    fun `toResource - Carry a standard claim declared under a string type whatever it holds`() = runTest {
        stubGenerated()

        val claim = claim(OpenIdConnectClaimId.BIRTHDATE, STRING)
        val resource = mapper.toResource(userId, listOf(collected(claim, "10/12/1815")))

        assertEquals("10/12/1815", resource.birthdate)
    }

    @Test
    fun `toResource - Carry a standard claim its property cannot carry as the type it was declared`() = runTest {
        stubGenerated()

        val claim = claim(OpenIdConnectClaimId.EMAIL, JSON)
        val document = mapOf("work" to "ada@example.com")
        val resource = mapper.toResource(userId, listOf(collected(claim, document)))

        assertNull(resource.email)
        assertEquals(mapOf(OpenIdConnectClaimId.EMAIL to document), resource.additionalClaims)
    }

    @Test
    fun `toResource - Carry the verified companion of a published claim beside its value`() = runTest {
        stubGenerated()

        val claim = published("employee_id", verifiedId = "employee_id_verified")
        val resource = mapper.toResource(userId, listOf(collected(claim, "42", true)))

        assertEquals(mapOf("employee_id" to "42", "employee_id_verified" to true), resource.additionalClaims)
    }

    @Test
    fun `toResource - Carry no property beside one this resource declares itself`() = runTest {
        stubGenerated()

        val resource = mapper.toResource(userId, listOf(collected(published("address"), "12 Mill Lane")))

        assertEquals(emptyMap<String, Any>(), resource.additionalClaims)
    }

    @Test
    fun `toResource - Carry no verified companion named after a declared property`() = runTest {
        stubGenerated()

        val claim = published("company_email", verifiedId = OpenIdConnectClaimId.EMAIL_VERIFIED)
        val resource = mapper.toResource(userId, listOf(collected(claim, "ada@example.com", true)))

        assertEquals(mapOf("company_email" to "ada@example.com"), resource.additionalClaims)
    }

    @Test
    fun `toResource - Carry neither the value nor the companion of a claim whose value was deleted`() = runTest {
        stubGenerated()

        val claim = published("employee_id", verifiedId = "employee_id_verified")
        val resource = mapper.toResource(userId, listOf(collected(claim, null, true)))

        assertEquals(emptyMap<String, Any>(), resource.additionalClaims)
    }

    @Test
    fun `toResource - Render an address component of every type as a string`() = runTest {
        stubGenerated()

        val resource = mapper.toResource(
            userId,
            listOf(
                collected(addressClaim(OpenIdConnectClaimId.STREET_ADDRESS, STRING), "5 Rue Ada"),
                collected(addressClaim(OpenIdConnectClaimId.LOCALITY, STRING), "Brussels"),
                collected(addressClaim(OpenIdConnectClaimId.POSTAL_CODE, NUMBER), 1000L)
            )
        )

        val address = requireNotNull(resource.address)
        assertEquals("1000", address.postalCode)
        assertEquals("5 Rue Ada\nBrussels, 1000", address.formatted)
    }

    @Test
    fun `toResource - Answer no address where no component carries a value`() = runTest {
        stubGenerated()

        val resource = mapper.toResource(
            userId,
            listOf(collected(addressClaim(OpenIdConnectClaimId.LOCALITY, STRING), null))
        )

        assertNull(resource.address)
    }

    private fun stubGenerated() {
        every { generatedClaimsManager.computeSubject(userId) } returns userId.toString()
        coEvery { generatedClaimsManager.computeUpdatedAt(userId) } returns null
    }

    private fun collected(claim: EnabledClaim, value: Any?, verified: Boolean? = null) = CollectedClaim(
        userId = userId,
        claim = claim,
        value = value,
        verified = verified,
        collectionDate = LocalDateTime.now(),
        verificationDate = null
    )

    private fun addressClaim(id: String, dataType: ClaimDataType) =
        claim(id, dataType, StandardClaimGroup.ADDRESS)

    /** A claim of the deployment's own, published here. */
    private fun published(id: String, verifiedId: String? = null) =
        claim(id, STRING, verifiedId = verifiedId, publishedIn = setOf(ClaimPublicationPlace.USERINFO))

    /** A claim of the deployment's own, published in the other channel alone. */
    private fun publishedElsewhere(id: String) =
        claim(id, STRING, publishedIn = setOf(ClaimPublicationPlace.ID_TOKEN))

    /** A claim of the deployment's own, carried here only for a request that names it. */
    private fun publishedHereOnRequest(id: String) = claim(
        id, STRING,
        publishedIn = setOf(ClaimPublicationPlace.ID_TOKEN),
        publishedInWhenRequested = setOf(ClaimPublicationPlace.USERINFO)
    )

    private fun requesting(vararg claimIds: String) =
        RequestedClaims(idTokenClaimIds = emptySet(), userInfoClaimIds = claimIds.toSet())

    private fun claim(
        id: String,
        dataType: ClaimDataType,
        group: ClaimGroup? = null,
        verifiedId: String? = null,
        publishedIn: Set<ClaimPublicationPlace> = ClaimPublicationPlace.entries.toSet(),
        publishedInWhenRequested: Set<ClaimPublicationPlace> = emptySet()
    ) = PersonalClaim(
        id = id,
        verifiedId = verifiedId,
        dataType = dataType,
        group = group,
        required = false,
        allowedValues = null,
        audienceId = null,
        publishedIn = publishedIn,
        publishedInWhenRequested = publishedInWhenRequested,
        acl = ClaimAcl(
            collectedInFlow = ClaimAclExpression("true"),
            readableByPerson = ClaimAclExpression("true"),
            writableByPerson = null,
            readableByClient = ClaimAclExpression("true"),
            writableByClient = null
        )
    )
}
