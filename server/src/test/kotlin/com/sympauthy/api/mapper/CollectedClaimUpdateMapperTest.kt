package com.sympauthy.api.mapper

import com.sympauthy.api.exception.LocalizedHttpException
import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.claim.manager.ClaimValueValidator
import com.sympauthy.business.claim.manager.CollectedClaimManager
import com.sympauthy.business.claim.model.CollectedClaimUpdate
import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.invitation.model.LockedClaim
import com.sympauthy.business.invitation.model.ProposedClaim
import io.micronaut.http.HttpStatus.BAD_REQUEST
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.util.*

@ExtendWith(MockKExtension::class)
class CollectedClaimUpdateMapperTest {

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var claimValueValidator: ClaimValueValidator

    @MockK
    lateinit var collectedClaimManager: CollectedClaimManager

    @InjectMockKs
    lateinit var mapper: CollectedClaimUpdateMapper

    /** A claim this deployment declares under [id], whose value the validator accepts. */
    private fun accept(id: String, value: Any?, cleaned: Any): EnabledClaim = declare(id).also {
        every { claimValueValidator.validateAndCleanValueForClaim(it, value) } returns Optional.of(cleaned)
    }

    /**
     * A claim this deployment declares under [id], whose value the validator refuses with [detailsId]
     * and the claim as a value to interpolate — as
     * [com.sympauthy.business.claim.manager.ClaimValueValidator] throws it.
     *
     * Its id is stubbed here rather than in [declare] because the mapper only reads the id of a claim
     * it refuses, and a stub nothing reads fails the run.
     */
    private fun refuse(id: String, value: Any?, detailsId: String): EnabledClaim = declare(id).also {
        every { it.id } returns id
        every { claimValueValidator.validateAndCleanValueForClaim(it, value) } throws
            recoverableBusinessExceptionOf(detailsId, "description.$detailsId", "claim" to id)
    }

    /** A claim this deployment declares under [id], whose blank [value] the validator clears. */
    private fun clear(id: String, value: Any?): EnabledClaim = declare(id).also {
        every { claimValueValidator.validateAndCleanValueForClaim(it, value) } returns Optional.empty()
    }

    private fun declare(id: String): EnabledClaim = mockk<EnabledClaim>().also {
        every { claimManager.findByIdOrNull(id) } returns it
    }

    @Test
    fun `toUpdates - Return an update per claim whose value passed validation`() {
        val email = accept("email", "someone@example.com", "someone@example.com")
        val name = accept("name", " Ada ", "Ada")

        val updates = mapper.toUpdates(linkedMapOf("email" to "someone@example.com", "name" to " Ada "))

        assertEquals(listOf(email, name), updates.map { it.claim })
        // The cleaned value, not the one submitted: the validator owns what is stored.
        assertEquals(listOf("someone@example.com", "Ada"), updates.map { it.value?.get() })
    }

    @Test
    fun `toUpdates - Keep a claim being cleared as an update carrying no value`() {
        val email = clear("email", "")

        val updates = mapper.toUpdates(linkedMapOf("email" to ""))

        assertEquals(listOf(email), updates.map { it.claim })
        assertTrue(updates.single().value?.isEmpty == true, "the claim is cleared, not left out")
    }

    @Test
    fun `toUpdates - Ignore a claim this deployment does not declare`() {
        val email = accept("email", "someone@example.com", "someone@example.com")
        every { claimManager.findByIdOrNull("unknown") } returns null

        val updates = mapper.toUpdates(linkedMapOf("unknown" to "value", "email" to "someone@example.com"))

        assertEquals(listOf(email), updates.map { it.claim })
    }

    @Test
    fun `toUpdates - Report every claim that was refused, not the first`() {
        refuse("email", 42, "user.claim_value_validator.invalid_type")
        refuse("birthdate", "31/02/2026", "user.claim_value_validator.invalid_date")
        accept("name", "Ada", "Ada")

        val exception = assertThrows<LocalizedHttpException> {
            mapper.toUpdates(linkedMapOf("email" to 42, "birthdate" to "31/02/2026", "name" to "Ada"))
        }

        assertEquals(listOf("email", "birthdate"), exception.propertyErrors.keys.toList())
        assertEquals(
            listOf("user.claim_value_validator.invalid_type", "user.claim_value_validator.invalid_date"),
            exception.propertyErrors.values.map { it.detailsId }
        )
        // The failure itself, so the values it carries reach the reader with it.
        assertEquals("email", exception.propertyErrors.getValue("email").values["claim"])
    }

    @Test
    fun `toUpdates - Refuse the payload as a bad request the caller can correct`() {
        refuse("email", 42, "user.claim_value_validator.invalid_type")

        val exception = assertThrows<LocalizedHttpException> { mapper.toUpdates(mapOf("email" to 42)) }

        assertEquals(BAD_REQUEST, exception.status)
        assertEquals("flow.claims.invalid", exception.detailsId)
        assertEquals("description.flow.claims.invalid", exception.descriptionId)
        assertTrue(exception.recoverable)
    }
    @Test
    fun `toUpdates - Refuse another value for a locked claim beside the values its own claims refuse`() {
        val email = accept("email", "other@example.com", "other@example.com")
        every { email.id } returns "email"
        refuse("birthdate", "31/02/2026", "user.claim_value_validator.invalid_date")
        val locked = LockedClaim(claim = email, value = "jane@enterprise.com")
        every { collectedClaimManager.areOneValue(email, "other@example.com", "jane@enterprise.com") } returns false

        val exception = assertThrows<LocalizedHttpException> {
            mapper.toUpdates(linkedMapOf("email" to "other@example.com", "birthdate" to "31/02/2026"), listOf(locked))
        }

        assertEquals("flow.claims.invalid", exception.detailsId)
        assertEquals(
            mapOf("email" to "flow.claims.locked", "birthdate" to "user.claim_value_validator.invalid_date"),
            exception.propertyErrors.mapValues { it.value.detailsId }
        )
        assertTrue(exception.propertyErrors.getValue("email").recoverable)
    }

    @Test
    fun `toUpdates - Accept the locked value however it is spelled, and answer no update for it`() {
        val email = accept("email", "Jane@Enterprise.com", "Jane@Enterprise.com")
        val name = accept("name", "Jane", "Jane")
        val locked = LockedClaim(claim = email, value = "jane@enterprise.com")
        every { collectedClaimManager.areOneValue(email, "Jane@Enterprise.com", "jane@enterprise.com") } returns true

        val updates = mapper.toUpdates(
            linkedMapOf("email" to "Jane@Enterprise.com", "name" to "Jane"),
            listOf(locked)
        )

        assertEquals(listOf(name), updates.map { it.claim })
    }

    @Test
    fun `toUpdates - Accept no value for a locked claim, and answer no update for it`() {
        val email = clear("email", "")
        val locked = LockedClaim(claim = email, value = "jane@enterprise.com")

        val updates = mapper.toUpdates(linkedMapOf("email" to ""), listOf(locked))

        assertEquals(emptyList<CollectedClaimUpdate>(), updates)
        verify(exactly = 0) { collectedClaimManager.areOneValue(any(), any(), any()) }
    }

    @Test
    fun `toUpdates - Answer a value its locked claim refuses with the claim's own code`() {
        val email = refuse("email", "not-an-email", "user.claim_value_validator.invalid_email")
        val locked = LockedClaim(claim = email, value = "jane@enterprise.com")

        val exception = assertThrows<LocalizedHttpException> {
            mapper.toUpdates(mapOf("email" to "not-an-email"), listOf(locked))
        }

        assertEquals("user.claim_value_validator.invalid_email", exception.propertyErrors.getValue("email").detailsId)
        verify(exactly = 0) { collectedClaimManager.areOneValue(any(), any(), any()) }
    }

    @Test
    fun `toUpdates - Answer a proposed claim the payload leaves out as an update carrying no value`() {
        val name = accept("name", "Ada", "Ada")
        val givenName = mockk<EnabledClaim> { every { id } returns "given_name" }
        val proposed = ProposedClaim(claim = givenName, value = "Jane")

        val updates = mapper.toUpdates(linkedMapOf("name" to "Ada"), proposedClaims = listOf(proposed))

        assertEquals(listOf(name, givenName), updates.map { it.claim })
        assertTrue(updates.last().value?.isEmpty == true, "the proposal is answered, not left awaiting")
    }

    @Test
    fun `toUpdates - Take the value submitted for a proposed claim`() {
        val givenName = accept("given_name", "Janet", "Janet")
        every { givenName.id } returns "given_name"
        val proposed = ProposedClaim(claim = givenName, value = "Jane")

        val updates = mapper.toUpdates(linkedMapOf("given_name" to "Janet"), proposedClaims = listOf(proposed))

        assertEquals(listOf("Janet"), updates.map { it.value?.get() })
    }
}
