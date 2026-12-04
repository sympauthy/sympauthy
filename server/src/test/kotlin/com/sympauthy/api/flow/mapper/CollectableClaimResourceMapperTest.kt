package com.sympauthy.api.flow.mapper

import com.sympauthy.business.claim.model.ClaimAcl
import com.sympauthy.business.claim.model.ClaimAclExpression
import com.sympauthy.business.claim.model.ClaimDataType
import com.sympauthy.business.claim.model.ClaimPublicationPlace
import com.sympauthy.business.claim.model.PersonalClaim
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

    private val employeeId = PersonalClaim(
        id = "employee_id",
        verifiedId = null,
        dataType = ClaimDataType.STRING,
        group = null,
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
    fun `toResource - Carry the hint defined for a claim`() {
        every { displayMessageSource.getMessage("claims.employee_id.hint", Locale.ENGLISH) } returns
            Optional.of("The number on your badge.")

        val resource = mapper.toResource(employeeId, Locale.ENGLISH)

        assertEquals("The number on your badge.", resource.hint)
    }

    @Test
    fun `toResource - Carry no hint for a claim whose hint is blank`() {
        every { displayMessageSource.getMessage("claims.employee_id.hint", Locale.ENGLISH) } returns Optional.of(" ")

        val resource = mapper.toResource(employeeId, Locale.ENGLISH)

        assertNull(resource.hint)
    }

    @Test
    fun `toResource - Carry no hint for a claim with none defined`() {
        val resource = mapper.toResource(employeeId, Locale.ENGLISH)

        assertNull(resource.hint)
    }
}
