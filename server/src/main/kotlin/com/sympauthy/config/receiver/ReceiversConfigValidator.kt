package com.sympauthy.config.receiver

import com.sympauthy.business.receiver.Callback
import com.sympauthy.business.receiver.Receiver
import com.sympauthy.business.receiver.ReceiverAuthorization
import com.sympauthy.business.receiver.ReceiverBackchannelLogout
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
     * it lacks, since that callback is sent to the one and signed with the other, and one writing either without
     * declaring the callback under `config.receiver.authorization.unnecessary`. A receiver declaring
     * [Callback.BACKCHANNEL_LOGOUT] without `backchannel-logout.uri` is refused under `config.missing`, and one
     * writing that endpoint without declaring the callback under `config.receiver.backchannel_logout.unnecessary`.
     *
     * A value is judged unnecessary only once callbacks were written and every one of them was read: a callback the
     * parser refused may be the one the value is for, and a receiver declaring none is refused for that alone.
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

        val allCallbacksRead = !parsed.callbacks.isNullOrEmpty() && parsed.callbacks.none { it == null }
        val declaresAuthorization = parsed.callbacks?.contains(Callback.AUTHORIZATION) == true
        if (declaresAuthorization) {
            if (!parsed.hasUrl) subCtx.addError(configExceptionOf("$configKeyPrefix.url", "config.missing"))
            if (!parsed.hasSecret) subCtx.addError(configExceptionOf("$configKeyPrefix.secret", "config.missing"))
        } else if (allCallbacksRead) {
            if (parsed.hasUrl) {
                subCtx.addError(configExceptionOf("$configKeyPrefix.url", "config.receiver.authorization.unnecessary"))
            }
            if (parsed.hasSecret) {
                subCtx.addError(
                    configExceptionOf("$configKeyPrefix.secret", "config.receiver.authorization.unnecessary")
                )
            }
        }

        val backchannelLogoutKey = "$configKeyPrefix.backchannel-logout.uri"
        val declaresBackchannelLogout = parsed.callbacks?.contains(Callback.BACKCHANNEL_LOGOUT) == true
        if (declaresBackchannelLogout && !parsed.hasBackchannelLogoutUri) {
            subCtx.addError(configExceptionOf(backchannelLogoutKey, "config.missing"))
        }
        if (!declaresBackchannelLogout && allCallbacksRead && parsed.hasBackchannelLogoutUri) {
            subCtx.addError(configExceptionOf(backchannelLogoutKey, "config.receiver.backchannel_logout.unnecessary"))
        }

        ctx.merge(subCtx)
        // A value still missing here for a callback the receiver declares was refused above or by the parser.
        if (subCtx.hasErrors || !allCallbacksRead) return null
        val authorization = if (declaresAuthorization) {
            ReceiverAuthorization(url = parsed.url ?: return null, secret = parsed.secret ?: return null)
        } else {
            null
        }
        val backchannelLogout = if (declaresBackchannelLogout) {
            ReceiverBackchannelLogout(uri = parsed.backchannelLogoutUri ?: return null)
        } else {
            null
        }

        return Receiver(
            id = parsed.id,
            authorization = authorization,
            backchannelLogout = backchannelLogout
        )
    }
}
