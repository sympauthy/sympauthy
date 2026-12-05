package com.sympauthy.api.flow.step.claims

import com.sympauthy.api.flow.mapper.CollectableClaimResourceMapper
import com.sympauthy.business.claim.model.ClaimAcl
import com.sympauthy.business.claim.model.ClaimAclExpression
import com.sympauthy.business.claim.model.ClaimDataType
import com.sympauthy.business.claim.model.ClaimGroup
import com.sympauthy.business.claim.model.ClaimPublicationPlace
import com.sympauthy.business.claim.model.CollectedClaim
import com.sympauthy.business.claim.model.DeclaredClaimGroup
import com.sympauthy.business.claim.model.PersonalClaim
import com.sympauthy.business.claim.model.StandardClaimGroup
import com.sympauthy.business.invitation.model.LockedClaim
import com.sympauthy.business.invitation.model.ProposedClaim
import com.sympauthy.business.provider.model.ProviderUserInfo
import com.sympauthy.business.provider.model.RawProviderClaims
import io.micronaut.context.MessageSource
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class ClaimsResourceMapperTest {

    @MockK
    lateinit var displayMessageSource: MessageSource

    private val mapper by lazy {
        ClaimsResourceMapper(displayMessageSource, CollectableClaimResourceMapper(displayMessageSource))
    }

    private val userId = UUID.randomUUID()
    private val now = LocalDateTime.of(2026, 12, 3, 12, 0)

    private val givenName = PersonalClaim(
        id = "given_name",
        verifiedId = null,
        dataType = ClaimDataType.STRING,
        group = null,
        required = false,
        allowedValues = null,
        audienceId = null,
        publishedIn = ClaimPublicationPlace.entries.toSet(),
        publishedInWhenRequested = emptySet(),
        acl = ClaimAcl(
            collectedInFlow = ClaimAclExpression("true"),
            readableByPerson = ClaimAclExpression("true"),
            writableByPerson = null,
            readableByClient = ClaimAclExpression("true"),
            writableByClient = null
        )
    )

    private val held = CollectedClaim(
        userId = userId,
        claim = givenName,
        value = "Jane",
        verified = null,
        collectionDate = now,
        verificationDate = null
    )

    private val provider = ProviderUserInfo(
        providerId = "google",
        userId = userId,
        linkDate = now,
        fetchDate = now,
        changeDate = now,
        sessionId = null,
        userInfo = RawProviderClaims(subject = "sub-123", givenName = "J.")
    )

    @BeforeEach
    fun nameEachClaimByItsIdentifier() {
        every { displayMessageSource.getMessage(any<String>(), any<String>(), any<Locale>()) } answers {
            secondArg()
        }
    }

    @BeforeEach
    fun defineNoHint() {
        every { displayMessageSource.getMessage(any<String>(), any<Locale>()) } returns Optional.empty()
    }

    @Test
    fun `toResource - Carry the hint defined for a claim`() {
        every { displayMessageSource.getMessage("claims.given_name.hint", Locale.ENGLISH) } returns
            Optional.of("As written on your passport.")

        val resource = mapper.toResource(
            collectableClaims = listOf(givenName),
            collectedClaims = emptyList(),
            providerUserInfoList = emptyList(),
            cancelUrl = null,
            backUrl = null,
            locale = Locale.ENGLISH
        ).claims!!.single()

        assertEquals("As written on your passport.", resource.hint)
    }

    @Test
    fun `toResource - Carry no hint for a claim whose hint is blank`() {
        every { displayMessageSource.getMessage("claims.given_name.hint", Locale.ENGLISH) } returns Optional.of(" ")

        val resource = mapper.toResource(
            collectableClaims = listOf(givenName),
            collectedClaims = emptyList(),
            providerUserInfoList = emptyList(),
            cancelUrl = null,
            backUrl = null,
            locale = Locale.ENGLISH
        ).claims!!.single()

        assertNull(resource.hint)
    }

    @Test
    fun `toResource - Carry no hint for a claim with none defined`() {
        val resource = mapper.toResource(
            collectableClaims = listOf(givenName),
            collectedClaims = emptyList(),
            providerUserInfoList = emptyList(),
            cancelUrl = null,
            backUrl = null,
            locale = Locale.ENGLISH
        ).claims!!.single()

        assertNull(resource.hint)
    }

    @Test
    fun `toResource - Name a group the deployment declares`() {
        val employeeId = givenName.copyIn(DeclaredClaimGroup("employment"))
        every {
            displayMessageSource.getMessage("claim-groups.employment.name", "employment", Locale.ENGLISH)
        } returns "Employment"

        val resource = toResource(employeeId)

        assertEquals("employment", resource.group)
        assertEquals("Employment", resource.groupName)
    }

    @Test
    fun `toResource - Name no standard group, which the flow names itself`() {
        val resource = toResource(givenName.copyIn(StandardClaimGroup.IDENTITY))

        assertEquals("identity", resource.group)
        assertNull(resource.groupName)
    }

    @Test
    fun `toResource - Offer what a provider asserts beside a claim that is not locked`() {
        val resource = mapper.toResource(
            collectableClaims = listOf(givenName),
            collectedClaims = listOf(held),
            providerUserInfoList = listOf(provider),
            cancelUrl = null,
            backUrl = null,
            locale = Locale.ENGLISH
        ).claims!!.single()

        assertFalse(resource.locked)
        assertEquals("Jane", resource.value)
        assertEquals("J.", resource.suggestedValue)
    }

    @Test
    fun `toResource - Offer nothing beside a claim the invitation locks`() {
        val resource = mapper.toResource(
            collectableClaims = listOf(givenName),
            collectedClaims = listOf(held),
            providerUserInfoList = listOf(provider),
            cancelUrl = null,
            backUrl = null,
            locale = Locale.ENGLISH,
            lockedClaims = listOf(LockedClaim(claim = givenName, value = "Jane"))
        ).claims!!.single()

        assertTrue(resource.locked)
        assertEquals("Jane", resource.value)
        assertNull(resource.suggestedValue)
    }

    @Test
    fun `toResource - Offer what the invitation proposes where no provider asserts a value`() {
        val resource = mapper.toResource(
            collectableClaims = listOf(givenName),
            collectedClaims = emptyList(),
            providerUserInfoList = emptyList(),
            cancelUrl = null,
            backUrl = null,
            locale = Locale.ENGLISH,
            proposedClaims = listOf(ProposedClaim(claim = givenName, value = "Jane"))
        ).claims!!.single()

        assertFalse(resource.collected)
        assertNull(resource.value)
        assertEquals("Jane", resource.suggestedValue)
    }

    @Test
    fun `toResource - Offer what a provider asserts over what the invitation proposes`() {
        val resource = mapper.toResource(
            collectableClaims = listOf(givenName),
            collectedClaims = emptyList(),
            providerUserInfoList = listOf(provider),
            cancelUrl = null,
            backUrl = null,
            locale = Locale.ENGLISH,
            proposedClaims = listOf(ProposedClaim(claim = givenName, value = "Jane"))
        ).claims!!.single()

        assertEquals("J.", resource.suggestedValue)
    }

    private fun toResource(claim: PersonalClaim) = mapper.toResource(
        collectableClaims = listOf(claim),
        collectedClaims = emptyList(),
        providerUserInfoList = emptyList(),
        cancelUrl = null,
        backUrl = null,
        locale = Locale.ENGLISH
    ).claims!!.single()

    private fun PersonalClaim.copyIn(group: ClaimGroup) = PersonalClaim(
        id = id,
        verifiedId = verifiedId,
        dataType = dataType,
        group = group,
        required = required,
        allowedValues = allowedValues,
        audienceId = audienceId,
        publishedIn = publishedIn,
        publishedInWhenRequested = publishedInWhenRequested,
        acl = acl
    )
}
