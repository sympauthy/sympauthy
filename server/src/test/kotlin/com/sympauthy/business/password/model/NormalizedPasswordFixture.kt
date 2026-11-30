package com.sympauthy.business.password.model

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
