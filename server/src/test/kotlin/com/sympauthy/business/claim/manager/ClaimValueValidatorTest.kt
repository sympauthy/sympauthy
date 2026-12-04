package com.sympauthy.business.claim.manager

import com.sympauthy.business.claim.mapper.ClaimValueMapper
import com.sympauthy.business.claim.model.ClaimDataType
import com.sympauthy.business.claim.model.ClaimDataType.BOOLEAN
import com.sympauthy.business.claim.model.ClaimDataType.DATE
import com.sympauthy.business.claim.model.ClaimDataType.EMAIL
import com.sympauthy.business.claim.model.ClaimDataType.JSON
import com.sympauthy.business.claim.model.ClaimDataType.LOCALE
import com.sympauthy.business.claim.model.ClaimDataType.NUMBER
import com.sympauthy.business.claim.model.ClaimDataType.PHONE_NUMBER
import com.sympauthy.business.claim.model.ClaimDataType.STRING
import com.sympauthy.business.claim.model.ClaimDataType.TIMEZONE
import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.exception.assertThrowsLocalizedException
import io.micronaut.serde.ObjectMapper
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(MockKExtension::class)
class ClaimValueValidatorTest {

    /** The real one, because the size a value is held to is measured on what it serializes. */
    @SpyK
    var claimValueMapper = ClaimValueMapper(ObjectMapper.getDefault())

    @InjectMockKs
    lateinit var validator: ClaimValueValidator

    /**
     * A claim of the type the validator checks a value against, held to [maxSize] or to none; the rest
     * is read per path.
     */
    private fun mockClaimOfType(type: ClaimDataType, maxSize: Int? = null): EnabledClaim = mockk {
        every { dataType } returns type
        every { this@mockk.maxSize } returns maxSize
    }

    /** A JSON claim, which holds no allowed values. */
    private fun mockJsonClaim(maxSize: Int? = null): EnabledClaim = mockClaimOfType(JSON, maxSize).also {
        every { it.allowedValues } returns null
    }

    private fun mockStringClaim(): EnabledClaim = mockClaimOfType(STRING)

    /** A number claim — one of the two types whose value is not exchanged as a string. */
    private fun mockNumberClaim(): EnabledClaim = mockClaimOfType(NUMBER)

    /** A boolean claim — the other. */
    private fun mockBooleanClaim(): EnabledClaim = mockClaimOfType(BOOLEAN)

    @Test
    fun `validateAndCleanValueForClaim - Returns empty Optional for null value`() {
        // A null value is never type-checked, but the allowed values are still consulted.
        val claim = mockk<EnabledClaim> { every { allowedValues } returns null }
        val result = validator.validateAndCleanValueForClaim(claim, null)
        assertTrue(result.isEmpty)
    }

    @Test
    fun `validateAndCleanValueForClaim - Throws if value type does not match claim dataType`() {
        val claim = mockClaimOfType(STRING)
        every { claim.id } returns "test_claim"
        assertThrowsLocalizedException("user.claim_value_validator.invalid_type") {
            validator.validateAndCleanValueForClaim(claim, 123)
        }
    }

    @Test
    fun `validateAndCleanValueForClaim - Names the refused type the way the API publishes it`() {
        // phone-number in the configuration file, PHONE_NUMBER in Kotlin, phone_number to whoever reads this.
        val claim = mockk<EnabledClaim> {
            every { dataType } returns PHONE_NUMBER
            every { id } returns "phone_number"
        }
        val exception = assertThrowsLocalizedException("user.claim_value_validator.invalid_type") {
            validator.validateAndCleanValueForClaim(claim, true)
        }
        assertEquals("phone_number", exception.values["type"])
    }

    @Test
    fun `validateAndCleanValueForClaim - Throws if value not in allowedValues`() {
        val claim = mockStringClaim()
        every { claim.allowedValues } returns emptyList()
        assertThrowsLocalizedException("user.claim_value_validator.invalid_value") {
            validator.validateAndCleanValueForClaim(claim, "value")
        }
    }

    @Test
    fun `validateAndCleanValueForClaim - Accepts a JSON object as it was submitted`() {
        val document = mapOf("theme" to "dark", "panels" to listOf("grants", "users"))
        val result = validator.validateAndCleanValueForClaim(mockJsonClaim(), document)
        assertEquals(document, result.get())
    }

    @Test
    fun `validateAndCleanValueForClaim - Holds an empty JSON object as a value`() {
        val result = validator.validateAndCleanValueForClaim(mockJsonClaim(), emptyMap<String, Any>())
        assertEquals(emptyMap<String, Any>(), result.get())
    }

    @Test
    fun `validateAndCleanValueForClaim - Throws for a JSON array`() {
        assertThrowsLocalizedException("user.claim_value_validator.invalid_json") {
            validator.validateAndCleanValueForClaim(mockJsonClaim(), listOf(1, 2))
        }
    }

    @Test
    fun `validateAndCleanValueForClaim - Throws for a string submitted to a JSON claim`() {
        // Even one holding the text of an object: a document submitted as a string would be stored as one.
        assertThrowsLocalizedException("user.claim_value_validator.invalid_json") {
            validator.validateAndCleanValueForClaim(mockJsonClaim(), """{"theme": "dark"}""")
        }
    }

    @Test
    fun `validateAndCleanValueForClaim - Throws for a value larger than the claim's max size`() {
        // {"theme":"dark"} is 16 bytes once serialized.
        val exception = assertThrowsLocalizedException("user.claim_value_validator.too_large") {
            validator.validateAndCleanValueForClaim(mockJsonClaim(maxSize = 15), mapOf("theme" to "dark"))
        }
        assertEquals("15", exception.values["maxSize"])
    }

    @Test
    fun `validateAndCleanValueForClaim - Accepts a value exactly the claim's max size`() {
        val result = validator.validateAndCleanValueForClaim(mockJsonClaim(maxSize = 16), mapOf("theme" to "dark"))
        assertEquals(mapOf("theme" to "dark"), result.get())
    }

    @Test
    fun `validateAndCleanValueForClaim - Accepts value present in allowedValues`() {
        val claim = mockStringClaim()
        every { claim.allowedValues } returns listOf("allowed")
        val result = validator.validateAndCleanValueForClaim(claim, "allowed")
        assertTrue(result.isPresent)
        assertEquals("allowed", result.get())
    }

    @Test
    fun `validateAndCleanValueForClaim - Accepts any value when allowedValues is null`() {
        val claim = mockStringClaim()
        every { claim.allowedValues } returns null
        val result = validator.validateAndCleanValueForClaim(claim, "anything")
        assertTrue(result.isPresent)
        assertEquals("anything", result.get())
    }

    @Test
    fun `validateAndCleanValueForClaim - Reads a number submitted as a string as a Long`() {
        val claim = mockNumberClaim()
        every { claim.allowedValues } returns null
        val result = validator.validateAndCleanValueForClaim(claim, "42")
        assertEquals(42L, result.get())
    }

    @Test
    fun `validateAndCleanValueForClaim - Reads a number submitted as a number as a Long`() {
        val claim = mockNumberClaim()
        every { claim.allowedValues } returns null
        val result = validator.validateAndCleanValueForClaim(claim, 42)
        assertEquals(42L, result.get())
    }

    @Test
    fun `validateAndCleanValueForClaim - Reads a boolean submitted as a string as a Boolean`() {
        val claim = mockBooleanClaim()
        every { claim.allowedValues } returns null
        val result = validator.validateAndCleanValueForClaim(claim, "TRUE")
        assertEquals(true, result.get())
    }

    @Test
    fun `validateAndCleanValueForClaim - Reads a boolean submitted as a boolean as a Boolean`() {
        val claim = mockBooleanClaim()
        every { claim.allowedValues } returns null
        val result = validator.validateAndCleanValueForClaim(claim, false)
        assertEquals(false, result.get())
    }

    @Test
    fun `validateAndCleanValueForClaim - Matches an allowed boolean however it was submitted`() {
        // The configuration holds booleans, so the text a form posts matches only once it is cleaned.
        val claim = mockBooleanClaim()
        every { claim.allowedValues } returns listOf(true)
        assertEquals(true, validator.validateAndCleanValueForClaim(claim, "true").get())
        assertEquals(true, validator.validateAndCleanValueForClaim(claim, true).get())
    }

    @Test
    fun `validateAndCleanValueForClaim - Matches an allowed number however it was submitted`() {
        // The configuration holds longs, so neither representation matches until the value is cleaned.
        val claim = mockNumberClaim()
        every { claim.allowedValues } returns listOf(42L)
        assertEquals(42L, validator.validateAndCleanValueForClaim(claim, "42").get())
        assertEquals(42L, validator.validateAndCleanValueForClaim(claim, 42).get())
    }

    @Test
    fun `validateAndCleanValueForClaim - Throws if a number is not one of the allowed values`() {
        val claim = mockNumberClaim()
        every { claim.allowedValues } returns listOf(42L)
        assertThrowsLocalizedException("user.claim_value_validator.invalid_value") {
            validator.validateAndCleanValueForClaim(claim, 43)
        }
    }

    @Test
    fun `validateAndCleanValueForClaim - Consults the allowed values with the cleaned value`() {
        val claim = mockStringClaim()
        every { claim.allowedValues } returns listOf("allowed")
        val result = validator.validateAndCleanValueForClaim(claim, "  allowed  ")
        assertEquals("allowed", result.get())
    }

    @Test
    fun `validateAndCleanValueForClaim - Consults the allowed values with the cleaned value of a typed claim`() {
        // The padding was left on the value until it was compared, and the comparison refused what the
        // configuration plainly allows.
        val claim = mockClaimOfType(EMAIL)
        every { claim.allowedValues } returns listOf("user@example.com")
        val result = validator.validateAndCleanValueForClaim(claim, "  user@example.com  ")
        assertEquals("user@example.com", result.get())
    }

    @Test
    fun `validateAndCleanValueForClaim - Clears a claim carrying allowed values on a blank value`() {
        // A blank value clears the claim, and what is not being stored has nothing to be allowed against.
        // It is cleared before the claim's type is looked at, which is why none is stubbed here.
        val claim = mockk<EnabledClaim> { every { allowedValues } returns listOf("allowed") }
        assertTrue(validator.validateAndCleanValueForClaim(claim, "   ").isEmpty)
    }

    @Test
    fun `validateAndCleanStringForClaim - Returns empty Optional for blank string`() {
        // A blank string is refused before the claim is looked at at all.
        val claim = mockk<EnabledClaim>()
        val result = validator.validateAndCleanStringForClaim(claim, "   ")
        assertTrue(result.isEmpty)
    }

    @Test
    fun `validateAndCleanStringForClaim - Trims whitespace on STRING claims`() {
        val claim = mockStringClaim()
        val result = validator.validateAndCleanStringForClaim(claim, "  hello  ")
        assertTrue(result.isPresent)
        assertEquals("hello", result.get())
    }

    @Test
    fun `validateAndCleanStringForClaim - Trims whitespace on NUMBER claims`() {
        val claim = mockNumberClaim()
        val result = validator.validateAndCleanStringForClaim(claim, "  42  ")
        assertTrue(result.isPresent)
        assertEquals(42L, result.get())
    }

    @Test
    fun `validateAndCleanStringForClaim - Trims whitespace on BOOLEAN claims`() {
        val claim = mockClaimOfType(BOOLEAN)
        val result = validator.validateAndCleanStringForClaim(claim, "  TRUE  ")
        assertTrue(result.isPresent)
        assertEquals(true, result.get())
    }

    @Test
    fun `validateAndCleanStringForClaim - Trims whitespace on DATE claims`() {
        val claim = mockClaimOfType(DATE)
        val result = validator.validateAndCleanStringForClaim(claim, "  2024-01-15  ")
        assertTrue(result.isPresent)
        assertEquals("2024-01-15", result.get())
    }

    @Test
    fun `validateAndCleanStringForClaim - Trims whitespace on EMAIL claims`() {
        val claim = mockClaimOfType(EMAIL)
        val result = validator.validateAndCleanStringForClaim(claim, "  user@example.com  ")
        assertTrue(result.isPresent)
        assertEquals("user@example.com", result.get())
    }

    @Test
    fun `validateAndCleanStringForClaim - Takes the padding off an EMAIL claim and nothing else`() {
        val claim = mockClaimOfType(EMAIL)
        assertEquals("User@Example.COM", validator.validateAndCleanStringForClaim(claim, " User@Example.COM ").get())
    }

    @Test
    fun `validateAndCleanStringForClaim - Keeps the case of a STRING claim`() {
        // How somebody capitalises their own name is theirs to decide; what comparisons are made in is a
        // second spelling `collected_claims` holds beside this one.
        val claim = mockStringClaim()
        assertEquals("Alice", validator.validateAndCleanStringForClaim(claim, "Alice").get())
    }

    @Test
    fun `validateAndCleanStringForClaim - Trims whitespace on PHONE_NUMBER claims`() {
        // The padded number was refused as not conforming to E.164, which it does.
        val claim = mockClaimOfType(PHONE_NUMBER)
        val result = validator.validateAndCleanStringForClaim(claim, "  +15551234567  ")
        assertTrue(result.isPresent)
        assertEquals("+15551234567", result.get())
    }

    @Test
    fun `validateAndCleanStringForClaim - Trims whitespace on TIMEZONE claims`() {
        // The padded time zone was refused as not being one, which it is.
        val claim = mockClaimOfType(TIMEZONE)
        val result = validator.validateAndCleanStringForClaim(claim, "  Europe/Paris  ")
        assertTrue(result.isPresent)
        assertEquals("Europe/Paris", result.get())
    }

    @Test
    fun `validateAndCleanNumberForClaim - Accepts a negative whole number`() {
        val result = validator.validateAndCleanNumberForClaim("-7")
        assertEquals(-7L, result.get())
    }

    @Test
    fun `validateAndCleanNumberForClaim - Accepts a whole number written with a decimal point`() {
        // 42.0 and 42 are the same number; which one arrives is the JSON parser's choice, not the client's.
        assertEquals(42L, validator.validateAndCleanNumberForClaim(42.0).get())
        assertEquals(42L, validator.validateAndCleanNumberForClaim("42.0").get())
    }

    @Test
    fun `validateAndCleanNumberForClaim - Throws on a fraction`() {
        assertThrowsLocalizedException("user.claim_value_validator.invalid_number") {
            validator.validateAndCleanNumberForClaim(1.5)
        }
    }

    @Test
    fun `validateAndCleanNumberForClaim - Throws past the range of a Long`() {
        assertThrowsLocalizedException("user.claim_value_validator.invalid_number") {
            validator.validateAndCleanNumberForClaim("9223372036854775808")
        }
    }

    @Test
    fun `validateAndCleanNumberForClaim - Throws on a value that is not a number`() {
        assertThrowsLocalizedException("user.claim_value_validator.invalid_number") {
            validator.validateAndCleanNumberForClaim(true)
        }
    }

    @Test
    fun `validateAndCleanBooleanForClaim - Reads either truth value out of the word it spells`() {
        assertEquals(true, validator.validateAndCleanBooleanForClaim("True").get())
        assertEquals(false, validator.validateAndCleanBooleanForClaim("FALSE").get())
    }

    @Test
    fun `validateAndCleanBooleanForClaim - Throws on a value that names neither truth value`() {
        assertThrowsLocalizedException("user.claim_value_validator.invalid_boolean") {
            validator.validateAndCleanBooleanForClaim("yes")
        }
    }

    @Test
    fun `validateEmailForClaim - Accepts valid email`() {
        val result = validator.validateEmailForClaim("user@example.com")
        assertTrue(result.isPresent)
        assertEquals("user@example.com", result.get())
    }

    @Test
    fun `validateEmailForClaim - Returns the address as it was written`() {
        // Two spellings of one address are one identity, but that is settled by the spelling they are
        // compared in rather than by rewriting what somebody typed.
        assertEquals("User@Example.COM", validator.validateEmailForClaim("User@Example.COM").get())
    }

    @Test
    fun `validateEmailForClaim - Throws on missing @`() {
        assertThrowsLocalizedException("user.claim_value_validator.invalid_email") {
            validator.validateEmailForClaim("userexample.com")
        }
    }

    @Test
    fun `validateEmailForClaim - Throws on empty local part`() {
        assertThrowsLocalizedException("user.claim_value_validator.invalid_email") {
            validator.validateEmailForClaim("@example.com")
        }
    }

    @Test
    fun `validateEmailForClaim - Throws on empty domain`() {
        assertThrowsLocalizedException("user.claim_value_validator.invalid_email") {
            validator.validateEmailForClaim("user@")
        }
    }

    @Test
    fun `validatePhoneNumberForClaim - Accepts valid phone number`() {
        val result = validator.validatePhoneNumberForClaim("+15551234567")
        assertTrue(result.isPresent)
        assertEquals("+15551234567", result.get())
    }

    @Test
    fun `validatePhoneNumberForClaim - Accepts minimal phone number`() {
        val result = validator.validatePhoneNumberForClaim("+1")
        assertTrue(result.isPresent)
        assertEquals("+1", result.get())
    }

    @Test
    fun `validatePhoneNumberForClaim - Accepts max-length phone number`() {
        val result = validator.validatePhoneNumberForClaim("+123456789012345")
        assertTrue(result.isPresent)
        assertEquals("+123456789012345", result.get())
    }

    @Test
    fun `validatePhoneNumberForClaim - Throws on missing plus prefix`() {
        assertThrowsLocalizedException("user.claim_value_validator.invalid_phone_number") {
            validator.validatePhoneNumberForClaim("15551234567")
        }
    }

    @Test
    fun `validatePhoneNumberForClaim - Throws on letters in number`() {
        assertThrowsLocalizedException("user.claim_value_validator.invalid_phone_number") {
            validator.validatePhoneNumberForClaim("+1555abc4567")
        }
    }

    @Test
    fun `validatePhoneNumberForClaim - Throws on too many digits`() {
        assertThrowsLocalizedException("user.claim_value_validator.invalid_phone_number") {
            validator.validatePhoneNumberForClaim("+1234567890123456")
        }
    }

    @Test
    fun `validatePhoneNumberForClaim - Throws on plus only`() {
        assertThrowsLocalizedException("user.claim_value_validator.invalid_phone_number") {
            validator.validatePhoneNumberForClaim("+")
        }
    }

    @Test
    fun `validateDateForClaim - Accepts valid date`() {
        val result = validator.validateDateForClaim("2024-01-15")
        assertTrue(result.isPresent)
        assertEquals("2024-01-15", result.get())
    }

    @Test
    fun `validateDateForClaim - Throws on invalid date format`() {
        assertThrowsLocalizedException("user.claim_value_validator.invalid_date") {
            validator.validateDateForClaim("15/01/2024")
        }
    }

    @Test
    fun `validateDateForClaim - Throws on a day the month does not have`() {
        // A lenient parser rolls it into the following month and stores the day that does not exist.
        assertThrowsLocalizedException("user.claim_value_validator.invalid_date") {
            validator.validateDateForClaim("2024-02-31")
        }
    }

    @Test
    fun `validateDateForClaim - Throws on a month that is not one`() {
        assertThrowsLocalizedException("user.claim_value_validator.invalid_date") {
            validator.validateDateForClaim("2024-13-01")
        }
    }

    @Test
    fun `validateDateForClaim - Throws on a date carrying anything after it`() {
        // The value is stored as submitted, so a parser stopping at the end of the date stores the rest.
        assertThrowsLocalizedException("user.claim_value_validator.invalid_date") {
            validator.validateDateForClaim("2024-01-15 and more")
        }
    }

    @Test
    fun `validateDateForClaim - Throws on a month and a day written without their leading zero`() {
        assertThrowsLocalizedException("user.claim_value_validator.invalid_date") {
            validator.validateDateForClaim("2024-1-5")
        }
    }

    @Test
    fun `validateTimeZoneForClaim - Accepts valid timezone`() {
        val result = validator.validateTimeZoneForClaim("Europe/Paris")
        assertTrue(result.isPresent)
        assertEquals("Europe/Paris", result.get())
    }

    @Test
    fun `validateTimeZoneForClaim - Throws on invalid timezone`() {
        assertThrowsLocalizedException("user.claim_value_validator.invalid_time_zone") {
            validator.validateTimeZoneForClaim("Not/A/Timezone")
        }
    }

    @Test
    fun `validateAndCleanLocaleForClaim - Answers a language tag in its canonical case`() {
        assertEquals("en-US", validator.validateAndCleanLocaleForClaim("en-us").get())
        assertEquals("zh-Hant-TW", validator.validateAndCleanLocaleForClaim("ZH-hant-tw").get())
        assertEquals("fr", validator.validateAndCleanLocaleForClaim("fr").get())
    }

    @Test
    fun `validateAndCleanLocaleForClaim - Answers a code ISO 639 replaced as the code that replaced it`() {
        assertEquals("he", validator.validateAndCleanLocaleForClaim("iw").get())
    }

    @Test
    fun `validateAndCleanLocaleForClaim - Throws on a value that is not a language tag`() {
        listOf("not a language", "en_US", "english", "x-private").forEach { value ->
            assertThrowsLocalizedException("user.claim_value_validator.invalid_locale") {
                validator.validateAndCleanLocaleForClaim(value)
            }
        }
    }

    @Test
    fun `validateAndCleanValueForClaim - Matches an allowed language however its tag was cased`() {
        // The configuration holds tags in their canonical case, so the submitted one matches once cleaned.
        val claim = mockClaimOfType(LOCALE)
        every { claim.allowedValues } returns listOf("en-US")
        assertEquals("en-US", validator.validateAndCleanValueForClaim(claim, " en-us ").get())
    }

    @Test
    fun `cleanValueForClaimOrNull - Answers the value the claim would store`() {
        val claim = mockClaimOfType(EMAIL)
        every { claim.allowedValues } returns null
        assertEquals("User@Example.COM", validator.cleanValueForClaimOrNull(claim, " User@Example.COM "))
    }

    @Test
    fun `cleanValueForClaimOrNull - Answers none where the claim could hold no such value`() {
        val claim = mockClaimOfType(EMAIL)
        assertNull(validator.cleanValueForClaimOrNull(claim, "not-an-address"))
    }

    @Test
    fun `cleanValueForClaimOrNull - Answers none for a value outside the allowed ones`() {
        val claim = mockStringClaim()
        every { claim.allowedValues } returns listOf("allowed")
        assertNull(validator.cleanValueForClaimOrNull(claim, "refused"))
    }

    @Test
    fun `cleanValueForClaimOrNull - Answers none where the value is no value at all`() {
        val claim = mockk<EnabledClaim> { every { allowedValues } returns null }
        assertNull(validator.cleanValueForClaimOrNull(claim, "   "))
        assertNull(validator.cleanValueForClaimOrNull(claim, null))
    }
}
