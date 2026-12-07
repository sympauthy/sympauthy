package com.sympauthy.config.receiver

import com.sympauthy.business.receiver.Callback
import com.sympauthy.business.receiver.Receiver
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.config.receiver.ReceiverConfigurationProperties.Companion.RECEIVERS_KEY
import com.sympauthy.config.refuseHealthReservedIdentifier
import com.sympauthy.platform.configName
import jakarta.inject.Singleton

@Singleton
class ReceiversConfigValidator {

    fun validate(
        ctx: ConfigParsingContext,
        parsed: List<ParsedReceiver>
    ): List<Receiver> {
        return parsed.mapNotNull { receiver -> validateReceiver(ctx, receiver) }
    }

    /**
     * Refuse a receiver declaring no callback under `config.receiver.callbacks.empty`: it would be a condition on
     * `/health` that nothing ever calls. A callback named twice is refused under
     * `config.receiver.callbacks.duplicate`, against the index it was repeated at, rather than read as one. A receiver
     * declaring [Callback.AUTHORIZATION] without a URL or a secret is refused under `config.missing` against the one
     * it lacks, since that callback is sent to the one and signed with the other.
     */
    private fun validateReceiver(
        ctx: ConfigParsingContext,
        parsed: ParsedReceiver
    ): Receiver? {
        val subCtx = ctx.child()
        val configKeyPrefix = "$RECEIVERS_KEY.${parsed.id}"

        subCtx.refuseHealthReservedIdentifier(configKeyPrefix, parsed.id)

        if (parsed.callbacks.isNullOrEmpty()) {
            subCtx.addError(configExceptionOf("$configKeyPrefix.callbacks", "config.receiver.callbacks.empty"))
        }
        val seen = mutableSetOf<Callback>()
        parsed.callbacks.orEmpty().forEachIndexed { index, callback ->
            if (callback != null && !seen.add(callback)) {
                subCtx.addError(
                    configExceptionOf(
                        "$configKeyPrefix.callbacks[$index]", "config.receiver.callbacks.duplicate",
                        "callback" to callback.configName
                    )
                )
            }
        }

        if (parsed.callbacks?.contains(Callback.AUTHORIZATION) == true) {
            if (!parsed.hasUrl) subCtx.addError(configExceptionOf("$configKeyPrefix.url", "config.missing"))
            if (!parsed.hasSecret) subCtx.addError(configExceptionOf("$configKeyPrefix.secret", "config.missing"))
        }

        ctx.merge(subCtx)
        // A value still missing here was refused above or by the parser: every callback the server makes today is
        // the authorization one, which requires both the URL and the secret.
        val callbacks = parsed.callbacks?.takeIf { it.none { callback -> callback == null } }
        if (subCtx.hasErrors || callbacks == null || parsed.url == null || parsed.secret == null) return null

        return Receiver(
            id = parsed.id,
            url = parsed.url,
            secret = parsed.secret,
            callbacks = callbacks.filterNotNull().toSet()
        )
    }
}
