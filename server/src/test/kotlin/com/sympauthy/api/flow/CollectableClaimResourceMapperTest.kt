package com.sympauthy.api.flow

import com.sympauthy.business.claim.ClaimAcl
import com.sympauthy.business.claim.ClaimAclExpression
import com.sympauthy.business.claim.ClaimDataType
import com.sympauthy.business.claim.ClaimGroup
import com.sympauthy.business.claim.ClaimPublicationPlace
import com.sympauthy.business.claim.DeclaredClaimGroup
import com.sympauthy.business.claim.PersonalClaim
import com.sympauthy.business.claim.StandardClaimGroup
import com.sympauthy.business.invitation.LockedClaim
import com.sympauthy.business.invitation.ProposedClaim
import io.micronaut.context.MessageSource
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.util.*

@ExtendWith(MockKExtension::class)
class CollectableClaimResourceMapperTest {

    @MockK
    lateinit var displayMessageSource: MessageSource

    @InjectMockKs
    lateinit var mapper: CollectableClaimResourceMapper

    private fun employeeId(group: ClaimGroup? = null) = PersonalClaim(
        id = "employee_id",
        verifiedId = null,
        dataType = ClaimDataType.STRING,
        group = group,
        required = true,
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
    fun `toResources - Suggest the value the invitation proposes, unlocked`() {
        val claim = employeeId()

        val resource = mapper.toResources(
            claims = listOf(claim),
            locale = Locale.ENGLISH,
            proposedClaims = listOf(ProposedClaim(claim = claim, value = "E-1234"))
        ).single()

        assertEquals(false, resource.locked)
        assertNull(resource.value)
        assertEquals("E-1234", resource.suggestedValue)
    }

    @Test
    fun `toResources - Carry the value the invitation locks, with no suggestion`() {
        val claim = employeeId()

        val resource = mapper.toResources(
            claims = listOf(claim),
            locale = Locale.ENGLISH,
            lockedClaims = listOf(LockedClaim(claim = claim, value = "E-1234"))
        ).single()

        assertEquals(true, resource.locked)
        assertEquals("E-1234", resource.value)
        assertNull(resource.suggestedValue)
    }

    @Test
    fun `toResource - Carry the hint defined for a claim`() {
        every { displayMessageSource.getMessage("claims.employee_id.hint", Locale.ENGLISH) } returns
            Optional.of("The number on your badge.")

        val resource = mapper.toResource(employeeId(), Locale.ENGLISH)

        assertEquals("The number on your badge.", resource.hint)
    }

    @Test
    fun `toResource - Carry no hint for a claim whose hint is blank`() {
        every { displayMessageSource.getMessage("claims.employee_id.hint", Locale.ENGLISH) } returns Optional.of(" ")

        val resource = mapper.toResource(employeeId(), Locale.ENGLISH)

        assertNull(resource.hint)
    }

    @Test
    fun `toResource - Carry no hint for a claim with none defined`() {
        val resource = mapper.toResource(employeeId(), Locale.ENGLISH)

        assertNull(resource.hint)
    }

    @Test
    fun `toResource - Name a group the configuration declares`() {
        every {
            displayMessageSource.getMessage("claim-groups.employment.name", "employment", Locale.ENGLISH)
        } returns "Employment"

        val resource = mapper.toResource(employeeId(DeclaredClaimGroup("employment")), Locale.ENGLISH)

        assertEquals("employment", resource.group)
        assertEquals("Employment", resource.groupName)
    }

    @Test
    fun `toResource - Name a group the configuration declares by its identifier where none is defined`() {
        val resource = mapper.toResource(employeeId(DeclaredClaimGroup("employment")), Locale.ENGLISH)

        assertEquals("employment", resource.groupName)
    }

    @Test
    fun `toResource - Name no standard group, which the flow names itself`() {
        val resource = mapper.toResource(employeeId(StandardClaimGroup.CONTACT), Locale.ENGLISH)

        assertEquals("contact", resource.group)
        assertNull(resource.groupName)
    }
}
