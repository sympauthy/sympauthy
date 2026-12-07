package com.sympauthy.config

import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.platform.health.ConditionHealthIndicator

/**
 * The word every collection publishes what it accepts under, which
 * `docs/standards/collection-standard.md` reserves: no configured item a route names by a string
 * may be identified by it, whatever its case.
 */
const val RESERVED_IDENTIFIER = "capabilities"

/**
 * Whether [identifier] is the one a capability document already answers for.
 *
 * A validator that must stop building the item asks this; every other one records the refusal
 * through [refuseReservedIdentifier] and carries on.
 */
fun isReservedIdentifier(identifier: String): Boolean =
    identifier.equals(RESERVED_IDENTIFIER, ignoreCase = true)

/**
 * Record `config.reserved_identifier` under [key] where [identifier] is the one a capability
 * document already answers for.
 */
fun ConfigParsingContext.refuseReservedIdentifier(key: String, identifier: String) {
    if (!isReservedIdentifier(identifier)) return
    addError(
        configExceptionOf(key, "config.reserved_identifier", "identifier" to identifier)
    )
}

/**
 * Record `config.health_reserved_identifier` under [key] where [identifier] is the key `/health` publishes an
 * indicator's impact under: a dependency an indicator lists by that id would be hidden by it when it degrades.
 *
 * The comparison keeps the case, since the keys of `/health` do.
 */
fun ConfigParsingContext.refuseHealthReservedIdentifier(key: String, identifier: String) {
    if (identifier != ConditionHealthIndicator.IMPACT) return
    addError(
        configExceptionOf(key, "config.health_reserved_identifier", "identifier" to identifier)
    )
}
