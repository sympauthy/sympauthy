package com.sympauthy.platform.database

/**
 * A statement refused before it was sent, because its text or a value bound to it holds a character
 * [the database cannot store][com.sympauthy.platform.isStorableText].
 *
 * It is not a failure of the database: nothing was sent to it. The value came from outside the server, so what meets
 * it is answered as a value the caller sent and has to change. See `docs/design/architecture.md`.
 */
class UnstorableTextException : RuntimeException("A statement holds a NUL character, which the database cannot store.")

/**
 * The refusal of a statement holding a text the database cannot store that caused this failure, wherever it was
 * wrapped on its way up, or null where there was none.
 */
fun Throwable.unstorableTextOrNull(): UnstorableTextException? =
    generateSequence(this) { it.cause }.filterIsInstance<UnstorableTextException>().firstOrNull()
