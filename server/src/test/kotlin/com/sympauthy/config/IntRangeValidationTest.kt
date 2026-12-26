package com.sympauthy.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class IntRangeValidationTest {

    @Test
    fun `validateIntInRange - Refuse a value below or above the range, naming both ends`() {
        listOf(0, 11).forEach { value ->
            val ctx = ConfigParsingContext()

            assertNull(validateIntInRange(ctx, "advanced.validation-code.length", "invalid_length", value, 1..10))

            val error = ctx.errors.single()
            assertEquals("advanced.validation-code.length", error.key, "value $value")
            assertEquals("invalid_length", error.messageId, "value $value")
            assertEquals(mapOf("min" to 1, "max" to 10), error.values, "value $value")
        }
    }

    @Test
    fun `validateIntInRange - Accept a value at either end of the range`() {
        listOf(1, 10).forEach { value ->
            val ctx = ConfigParsingContext()

            assertEquals(
                value,
                validateIntInRange(ctx, "advanced.validation-code.length", "invalid_length", value, 1..10)
            )

            assertEquals(emptyList<String>(), ctx.errors.map { it.messageId }, "value $value")
        }
    }

    @Test
    fun `validateIntInRange - Accept a value left unset`() {
        val ctx = ConfigParsingContext()

        assertNull(validateIntInRange(ctx, "advanced.validation-code.length", "invalid_length", null, 1..10))

        assertEquals(emptyList<String>(), ctx.errors.map { it.messageId })
    }
}
