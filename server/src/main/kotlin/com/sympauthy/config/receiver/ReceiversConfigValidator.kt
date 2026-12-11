package com.sympauthy.config.receiver

import com.sympauthy.business.receiver.Callback
import com.sympauthy.business.receiver.Receiver
import com.sympauthy.business.receiver.ReceiverAuthorization
import com.sympauthy.business.receiver.ReceiverBackchannelLogout
import com.sympauthy.business.receiver.ReceiverSharedSignals
import com.sympauthy.business.sharedsignals.SecurityEventType
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.config.receiver.ReceiverConfigurationProperties.Companion.RECEIVERS_KEY
import com.sympauthy.config.refuseHealthReservedIdentifier
import com.sympauthy.platform.configName
import jakarta.inject.Singleton
import java.net.URI
import java.net.URISyntaxException

@Singleton
class ReceiversConfigValidator {

    /**
     * Validate every receiver of [parsed], against the [issuer] the server signs with — null where it could not be
     * read, and is refused there — and the [rootUri] it is reached at.
     */
    fun validate(
        ctx: ConfigParsingContext,
        parsed: List<ParsedReceiver>,
        issuer: String?,
        rootUri: URI
    ): List<Receiver> {
        return parsed.mapNotNull { receiver -> validateReceiver(ctx, receiver, issuer, rootUri) }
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
     * A receiver declaring [Callback.SHARED_SIGNALS] is refused under `config.missing` without
     * `shared-signals.endpoint`, under `config.receiver.shared_signals.events.empty` where it lists no event, and under
     * `config.receiver.shared_signals.invalid_issuer` or `config.receiver.shared_signals.root_not_https` where
     * [issuer] or [rootUri] could not name a transmitter, as `docs/design/shared-signals.md` has them; one writing a
     * key under `shared-signals` without declaring the callback is refused under
     * `config.receiver.shared_signals.unnecessary`.
     *
     * A value is judged unnecessary only once callbacks were written and every one of them was read: a callback the
     * parser refused may be the one the value is for, and a receiver declaring none is refused for that alone.
     */
    private fun validateReceiver(
        ctx: ConfigParsingContext,
        parsed: ParsedReceiver,
        issuer: String?,
        rootUri: URI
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

        val sharedSignalsKey = "$configKeyPrefix.shared-signals"
        val declaresSharedSignals = parsed.callbacks?.contains(Callback.SHARED_SIGNALS) == true
        if (declaresSharedSignals) {
            if (!parsed.hasSharedSignalsEndpoint) {
                subCtx.addError(configExceptionOf("$sharedSignalsKey.endpoint", "config.missing"))
            }
            if (parsed.sharedSignalsEvents?.isEmpty() == true) {
                subCtx.addError(
                    configExceptionOf("$sharedSignalsKey.events", "config.receiver.shared_signals.events.empty")
                )
            }
            if (issuer != null && !isTransmitterIssuer(issuer)) {
                subCtx.addError(
                    configExceptionOf(
                        configKeyPrefix, "config.receiver.shared_signals.invalid_issuer", "issuer" to issuer
                    )
                )
            }
            if (rootUri.scheme != HTTPS) {
                subCtx.addError(
                    configExceptionOf(
                        configKeyPrefix, "config.receiver.shared_signals.root_not_https", "root" to rootUri.toString()
                    )
                )
            }
        }
        if (!declaresSharedSignals && allCallbacksRead && parsed.hasSharedSignals) {
            subCtx.addError(configExceptionOf(sharedSignalsKey, "config.receiver.shared_signals.unnecessary"))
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

        val sharedSignals = if (declaresSharedSignals) {
            ReceiverSharedSignals(
                endpoint = parsed.sharedSignalsEndpoint ?: return null,
                authorizationHeader = parsed.sharedSignalsAuthorizationHeader,
                events = parsed.sharedSignalsEvents?.map { it ?: return null }?.toSet()
                    ?: SecurityEventType.subscribableTypes.toSet()
            )
        } else {
            null
        }

        return Receiver(
            id = parsed.id,
            authorization = authorization,
            backchannelLogout = backchannelLogout,
            sharedSignals = sharedSignals
        )
    }

    /**
     * Whether [issuer] may be the issuer of a transmitter: an `https` URL with no path, query or fragment, a lone
     * terminating `/` aside. OpenID Shared Signals Framework 1.0 §7.1 has every event carry it as `iss`, and a path
     * would move the discovery document to a location of its own; §7.2 drops a terminating `/` before placing it.
     */
    private fun isTransmitterIssuer(issuer: String): Boolean {
        val uri = try {
            URI(issuer)
        } catch (_: URISyntaxException) {
            return false
        }
        val hasNoPath = uri.rawPath.isNullOrEmpty() || uri.rawPath == "/"
        return uri.scheme == HTTPS && !uri.host.isNullOrEmpty() && hasNoPath && uri.rawQuery == null &&
            uri.rawFragment == null
    }

    private companion object {
        const val HTTPS = "https"
    }
}
