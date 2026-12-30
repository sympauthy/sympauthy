package com.sympauthy.business.password

import java.text.Normalizer

/**
 * A password in Unicode Normalization Form C, the form every password is hashed, compared and held to the rules in,
 * so that two spellings of one text are one password. Only [of] builds one. See `docs/design/passwords.md`.
 */
@JvmInline
value class NormalizedPassword private constructor(val value: String) {

    companion object {
        /**
         * The most combining marks a password holds in a row, the limit UAX #15 §13 sets on a stream-safe text.
         */
        const val MAX_COMBINING_MARKS_IN_A_ROW = 30

        /**
         * Put [password] into Unicode Normalization Form C, or answer why it cannot be: it holds a surrogate that is
         * not half of a pair, or else a code point the Unicode version of the runtime leaves unassigned, or else more
         * than [MAX_COMBINING_MARKS_IN_A_ROW] combining marks in a row.
         *
         * An unpaired surrogate makes [password] no Unicode text at all, so it has no normal form, and the UTF-16
         * encoding the hash reads replaces it with U+FFFD: every password differing from it only there would match
         * one stored hash. The second refusal is the normalization process for stabilized strings of UAX #15 §12.1:
         * a later Unicode version may assign the code point as a combining mark that NFC reorders or composes, and a
         * password hashed under this version would then stop matching its own hash. The third bounds the reordering,
         * whose cost grows with the square of a run of marks. A mark stands in for UAX #15's non-starter, which
         * every non-starter is, since the runtime does not publish a code point's canonical combining class.
         */
        fun of(password: String): PasswordNormalization {
            var marksInARow = 0
            var unassigned = false
            var tooManyMarks = false
            for (codePoint in password.codePoints()) {
                when (Character.getType(codePoint).toByte()) {
                    Character.SURROGATE -> return PasswordNormalization.Refused.UNPAIRED_SURROGATE
                    Character.UNASSIGNED -> unassigned = true
                    Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> {
                        marksInARow++
                        if (marksInARow > MAX_COMBINING_MARKS_IN_A_ROW) tooManyMarks = true
                    }

                    else -> marksInARow = 0
                }
            }
            if (unassigned) return PasswordNormalization.Refused.UNASSIGNED_CODE_POINT
            if (tooManyMarks) return PasswordNormalization.Refused.TOO_MANY_COMBINING_MARKS
            return PasswordNormalization.Normalized(
                NormalizedPassword(Normalizer.normalize(password, Normalizer.Form.NFC))
            )
        }
    }
}

/**
 * What [NormalizedPassword.of] answers for a password: its normal form, or why it has none.
 */
sealed interface PasswordNormalization {

    data class Normalized(val password: NormalizedPassword) : PasswordNormalization

    enum class Refused : PasswordNormalization {
        UNPAIRED_SURROGATE,
        UNASSIGNED_CODE_POINT,
        TOO_MANY_COMBINING_MARKS
    }
}
