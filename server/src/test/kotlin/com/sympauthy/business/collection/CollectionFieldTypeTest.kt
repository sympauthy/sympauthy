package com.sympauthy.business.collection

import com.sympauthy.business.collection.CollectionFieldType.BOOLEAN
import com.sympauthy.business.collection.CollectionFieldType.DATE
import com.sympauthy.business.collection.CollectionFieldType.LOCALE
import com.sympauthy.business.collection.CollectionFieldType.NUMBER
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalDate

class CollectionFieldTypeTest {

    @Test
    fun `normalizeOrNull - Read a date off the value and off the text it is written as`() {
        val date = LocalDate.of(1990, 1, 2)

        assertEquals(date, DATE.normalizeOrNull(date))
        assertEquals(date, DATE.normalizeOrNull("1990-01-02"))
    }

    @Test
    fun `normalizeOrNull - Read a language tag as its canonical tag, and any other word as written`() {
        assertEquals("en-US", LOCALE.normalizeOrNull("en-us"))
        assertEquals("he", LOCALE.normalizeOrNull("iw"))
        assertEquals("English", LOCALE.normalizeOrNull("English"))
    }

    @Test
    fun `normalizeOrNull - Answer nothing for a value the type cannot read`() {
        assertEquals(null, DATE.normalizeOrNull("the second of January"))
        assertEquals(null, NUMBER.normalizeOrNull("a lot"))
        assertEquals(null, BOOLEAN.normalizeOrNull("yes"))
    }
}
