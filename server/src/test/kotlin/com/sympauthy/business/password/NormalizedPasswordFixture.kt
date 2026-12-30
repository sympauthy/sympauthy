package com.sympauthy.business.password

/**
 * The [NormalizedPassword] of [password], which the caller knows [NormalizedPassword.of] accepts.
 */
fun normalizedPasswordOf(password: String): NormalizedPassword =
    (NormalizedPassword.of(password) as PasswordNormalization.Normalized).password

/**
 * The first code point the runtime leaves unassigned, derived rather than written out so that a Unicode version
 * assigning a given code point fails no test.
 */
val unassignedCodePoint: String = String(
    Character.toChars((0..Character.MAX_CODE_POINT).first { Character.getType(it) == Character.UNASSIGNED.toInt() })
)

/**
 * A high surrogate with no low surrogate after it, as a JSON escape such as `\ud800` decodes.
 */
const val UNPAIRED_SURROGATE = "\uD800"
