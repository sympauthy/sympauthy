package com.sympauthy.data

/**
 * This text as a `LIKE` pattern matching it literally: each wildcard and the escape itself preceded by the escape,
 * which every dialect reads as the backslash.
 */
fun String.escapedForLike(): String = replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
