package com.sympauthy.config

import com.sympauthy.config.exception.configExceptionOf

/**
 * [value] where it is within [range], or null where it is not — reported to [ctx] under [configKey] as [messageId],
 * with the ends of [range] as `min` and `max` — or where [value] is null.
 */
fun validateIntInRange(
    ctx: ConfigParsingContext,
    configKey: String,
    messageId: String,
    value: Int?,
    range: IntRange
): Int? {
    if (value == null || value in range) return value
    ctx.addError(configExceptionOf(configKey, messageId, "min" to range.first, "max" to range.last))
    return null
}
