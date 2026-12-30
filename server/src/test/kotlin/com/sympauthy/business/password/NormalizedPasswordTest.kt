package com.sympauthy.business.password

import com.sympauthy.business.password.NormalizedPassword.Companion.MAX_COMBINING_MARKS_IN_A_ROW
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class NormalizedPasswordTest {

    @Test
    fun `of - Compose a letter typed with a combining accent`() {
        assertEquals(COMPOSED, normalizedPasswordOf(DECOMPOSED).value)
        assertEquals(COMPOSED, normalizedPasswordOf(COMPOSED).value)
    }

    @Test
    fun `of - Keep a character only alike another`() {
        assertEquals("Ｃrème", normalizedPasswordOf("Ｃrème").value)
    }

    @Test
    fun `of - Keep a character outside the Basic Multilingual Plane`() {
        assertEquals("crème\uD83D\uDE00", normalizedPasswordOf("crème\uD83D\uDE00").value)
    }

    @Test
    fun `of - Refuse a password holding an unpaired high surrogate`() {
        assertEquals(
            PasswordNormalization.Refused.UNPAIRED_SURROGATE,
            NormalizedPassword.of("pass${UNPAIRED_SURROGATE}word")
        )
    }

    @Test
    fun `of - Refuse a password holding an unpaired low surrogate`() {
        assertEquals(
            PasswordNormalization.Refused.UNPAIRED_SURROGATE,
            NormalizedPassword.of("pass\uDFFFword")
        )
    }

    @Test
    fun `of - Refuse an unpaired surrogate ahead of an unassigned code point`() {
        assertEquals(
            PasswordNormalization.Refused.UNPAIRED_SURROGATE,
            NormalizedPassword.of("a$unassignedCodePoint$UNPAIRED_SURROGATE")
        )
    }

    @Test
    fun `of - Refuse a password holding an unassigned code point`() {
        assertEquals(
            PasswordNormalization.Refused.UNASSIGNED_CODE_POINT,
            NormalizedPassword.of("crème$unassignedCodePoint")
        )
    }

    @Test
    fun `of - Refuse an unpaired surrogate ahead of too many combining marks`() {
        assertEquals(
            PasswordNormalization.Refused.UNPAIRED_SURROGATE,
            NormalizedPassword.of("a" + "\u0301".repeat(MAX_COMBINING_MARKS_IN_A_ROW + 1) + UNPAIRED_SURROGATE)
        )
    }

    @Test
    fun `of - Accept as many combining marks in a row as the limit, however many runs`() {
        val run = "a" + "̖́".repeat(MAX_COMBINING_MARKS_IN_A_ROW / 2)

        assertEquals(PasswordNormalization.Normalized::class, NormalizedPassword.of(run.repeat(3))::class)
    }

    @Test
    fun `of - Refuse one combining mark in a row more than the limit`() {
        assertEquals(
            PasswordNormalization.Refused.TOO_MANY_COMBINING_MARKS,
            NormalizedPassword.of("a" + "́".repeat(MAX_COMBINING_MARKS_IN_A_ROW + 1))
        )
    }

    @Test
    fun `of - Refuse an unassigned code point ahead of too many combining marks`() {
        assertEquals(
            PasswordNormalization.Refused.UNASSIGNED_CODE_POINT,
            NormalizedPassword.of("a" + "́".repeat(MAX_COMBINING_MARKS_IN_A_ROW + 1) + unassignedCodePoint)
        )
    }

    private companion object {
        const val COMPOSED = "crème brûlée"
        const val DECOMPOSED = "crème brûlée"
    }
}
