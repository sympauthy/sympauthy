package com.sympauthy.business.collection.manager

import com.sympauthy.api.util.criteriaOf
import com.sympauthy.business.audience.manager.AudienceManager
import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.claim.model.ApplicationClaim
import com.sympauthy.business.claim.model.Claim
import com.sympauthy.business.claim.model.ClaimAcl
import com.sympauthy.business.claim.model.ClaimDataType
import com.sympauthy.business.claim.model.ClaimGroup
import com.sympauthy.business.claim.model.ClaimKind
import com.sympauthy.business.claim.model.ClaimPublicationPlace
import com.sympauthy.business.claim.model.DeclaredClaimGroup
import com.sympauthy.business.claim.model.DisabledClaim
import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.claim.model.GeneratedClaim
import com.sympauthy.business.claim.model.OpenIdConnectClaimId
import com.sympauthy.business.claim.model.PersonalClaim
import com.sympauthy.business.claim.model.StandardClaimGroup
import com.sympauthy.business.collection.model.CollectionFieldValue
import com.sympauthy.business.collection.model.PageParams
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(MockKExtension::class)
class ClaimCollectionManagerTest {

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var audienceManager: AudienceManager

    @InjectMockKs
    lateinit var claimCollectionManager: ClaimCollectionManager

    private val acl = ClaimAcl(
        collectedInFlow = null,
        readableByPerson = null,
        writableByPerson = null,
        readableByClient = null,
        writableByClient = null
    )

    private fun claim(
        id: String,
        enabled: Boolean = true,
        required: Boolean = false,
        kind: ClaimKind? = ClaimKind.PERSONAL,
        group: ClaimGroup? = null
    ): Claim = when {
        !enabled -> DisabledClaim(
            id = id,
            verifiedId = null,
            dataType = ClaimDataType.STRING,
            kind = kind ?: ClaimKind.PERSONAL,
            group = group,
            required = required,
            allowedValues = null,
            acl = acl
        )
        kind == null -> GeneratedClaim(
            id = id,
            verifiedId = null,
            dataType = ClaimDataType.STRING,
            group = group,
            publishedIn = ClaimPublicationPlace.entries.toSet(),
            acl = acl
        )
        kind == ClaimKind.APPLICATION -> ApplicationClaim(
            id = id,
            verifiedId = null,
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
            verifiedId = null,
            dataType = ClaimDataType.STRING,
            group = group,
            required = required,
            allowedValues = null,
            publishedIn = ClaimPublicationPlace.entries.toSet(),
            publishedInWhenRequested = emptySet(),
            acl = acl
        )
    }

    private val customClaim = claim("custom")
    private val disabledClaim = claim("custom_disabled", enabled = false)
    private val requiredClaim = claim("custom_required", required = true)
    private val openIdClaim = claim(OpenIdConnectClaimId.EMAIL)
    private val applicationClaim = claim("loyalty_tier", kind = ClaimKind.APPLICATION)
    private val generatedClaim = claim(OpenIdConnectClaimId.SUB, kind = null)
    private val employmentClaim = claim("employee_id", group = DeclaredClaimGroup("employment"))

    private val firstPage = PageParams(page = 0, size = 20)

    @Test
    fun `listClaims - Keep every claim when the criteria name nothing`() = runTest {
        knownClaims(customClaim, disabledClaim, requiredClaim, openIdClaim)

        val result = claimCollectionManager.listClaims(criteriaOf(), firstPage)

        assertEquals(listOf(customClaim, disabledClaim, requiredClaim, openIdClaim), result.items)
    }

    @Test
    fun `listClaims - Keep the claims this deployment serves`() = runTest {
        knownClaims(customClaim, disabledClaim)

        val result = claimCollectionManager.listClaims(criteriaOf("enabled" to "true"), firstPage)

        assertEquals(listOf(customClaim), result.items)
    }

    @Test
    fun `listClaims - Keep the claims this deployment turned off`() = runTest {
        knownClaims(customClaim, disabledClaim)

        val result = claimCollectionManager.listClaims(criteriaOf("enabled" to "false"), firstPage)

        assertEquals(listOf(disabledClaim), result.items)
    }

    @Test
    fun `listClaims - Keep the claims the end-user must provide`() = runTest {
        knownClaims(customClaim, requiredClaim)

        val result = claimCollectionManager.listClaims(criteriaOf("required" to "true"), firstPage)

        assertEquals(listOf(requiredClaim), result.items)
    }

    @Test
    fun `listClaims - Keep the claims this deployment signs people in with`() = runTest {
        knownClaims(customClaim, openIdClaim, identifiers = listOf(openIdClaim as EnabledClaim))

        val result = claimCollectionManager.listClaims(criteriaOf("identifier" to "true"), firstPage)

        assertEquals(listOf(openIdClaim), result.items)
    }

    @Test
    fun `listClaims - Keep the claims of the origin the criterion names`() = runTest {
        knownClaims(customClaim, openIdClaim)

        val result = claimCollectionManager.listClaims(criteriaOf("origin" to "openid"), firstPage)

        assertEquals(listOf(openIdClaim), result.items)
    }

    @Test
    fun `listClaims - Keep the claims of the kind the criterion names`() = runTest {
        knownClaims(customClaim, applicationClaim, generatedClaim)

        val result = claimCollectionManager.listClaims(criteriaOf("kind" to "application"), firstPage)

        assertEquals(listOf(applicationClaim), result.items)
    }

    @Test
    fun `listClaims - Keep the claims this server answers for itself, which are of neither kind`() = runTest {
        knownClaims(customClaim, applicationClaim, generatedClaim)

        val result = claimCollectionManager.listClaims(criteriaOf("kind.is_null" to "true"), firstPage)

        assertEquals(listOf(generatedClaim), result.items)
    }

    @Test
    fun `listClaims - Keep the claims of a group the deployment declares`() = runTest {
        knownClaims(customClaim, employmentClaim)

        val result = claimCollectionManager.listClaims(criteriaOf("group" to "employment"), firstPage)

        assertEquals(listOf(employmentClaim), result.items)
    }

    @Test
    fun `capabilities - Name a standard group under the field's key, and a declared one under its own`() = runTest {
        knownClaims(customClaim, employmentClaim)

        val values = claimCollectionManager.capabilities().fields.single { it.name == "group" }.values!!

        assertEquals(
            StandardClaimGroup.entries.map { CollectionFieldValue(it.id, "fields.claim_group.${it.id}") } +
                CollectionFieldValue("employment", "claim-groups.employment"),
            values
        )
    }

    @Test
    fun `listClaims - Keep the claims every criterion names`() = runTest {
        knownClaims(customClaim, disabledClaim, requiredClaim, openIdClaim)

        val criteria = criteriaOf("enabled" to "true", "required" to "true", "origin" to "custom")
        val result = claimCollectionManager.listClaims(criteria, firstPage)

        assertEquals(listOf(requiredClaim), result.items)
    }

    @Test
    fun `listClaims - Keep the claims an identifier is a fragment of`() = runTest {
        knownClaims(customClaim, requiredClaim, openIdClaim)

        val result = claimCollectionManager.listClaims(criteriaOf("id.contains" to "REQUIRED"), firstPage)

        assertEquals(listOf(requiredClaim), result.items)
    }

    @Test
    fun `listClaims - Keep the claims a free text search matches`() = runTest {
        knownClaims(customClaim, requiredClaim, openIdClaim)

        val result = claimCollectionManager.listClaims(criteriaOf(query = "mail"), firstPage)

        assertEquals(listOf(openIdClaim), result.items)
    }

    @Test
    fun `listClaims - Order by identifier where the caller named no order`() = runTest {
        knownClaims(claim("b"), claim("a_disabled", enabled = false), claim("a"))

        val result = claimCollectionManager.listClaims(criteriaOf(), firstPage)

        assertEquals(listOf("a", "a_disabled", "b"), result.items.map { it.id })
    }

    @Test
    fun `listClaims - Order by the keys the caller named, then by identifier`() = runTest {
        knownClaims(claim("b", required = true), claim("a"), claim("c", required = true))

        val result = claimCollectionManager.listClaims(criteriaOf(sort = "-required"), firstPage)

        assertEquals(listOf("b", "c", "a"), result.items.map { it.id })
    }

    @Test
    fun `listClaims - Return the page the parameters name, out of everything the criteria kept`() = runTest {
        knownClaims(claim("a"), claim("b"), claim("c"))

        val result = claimCollectionManager.listClaims(criteriaOf(), PageParams(1, 2))

        assertEquals(listOf("c"), result.items.map { it.id })
        assertEquals(1, result.page)
        assertEquals(2, result.size)
        assertEquals(3, result.total)
    }

    private fun knownClaims(vararg claims: Claim, identifiers: List<EnabledClaim> = emptyList()) {
        every { claimManager.listAllClaims() } returns claims.toList()
        every { claimManager.listIdentifierClaims() } returns identifiers
        every { audienceManager.listAudiences() } returns emptyList()
    }

    private suspend fun criteriaOf(
        vararg filters: Pair<String, String>,
        sort: String? = null,
        query: String? = null
    ) = claimCollectionManager.capabilities().criteriaOf(*filters, sort = sort, query = query)
}
