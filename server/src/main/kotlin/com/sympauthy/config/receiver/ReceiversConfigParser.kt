package com.sympauthy.config.receiver

import com.sympauthy.business.receiver.Callback
import com.sympauthy.business.sharedsignals.SecurityEventType
import com.sympauthy.config.ConfigParser
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.ConfigTemplateResolver
import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.config.receiver.ReceiverConfigurationProperties.Companion.RECEIVERS_KEY
import io.micronaut.http.uri.UriBuilder
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.net.URI

data class ParsedReceiver(
    val id: String,
    val url: URI?,
    /** Whether a URL was written, so that one missing is told from one the parser refused. */
    val hasUrl: Boolean,
    val secret: String?,
    /** Whether a secret was written, so that one missing is told from one the parser refused. */
    val hasSecret: Boolean,
    /**
     * The callbacks as written, each null where it named none the server makes; null where no list was written.
     */
    val callbacks: List<Callback?>?,
    /** Where logout tokens are posted, null where none was written or the parser refused it. */
    val backchannelLogoutUri: URI?,
    /** Whether that endpoint was written, so that one missing is told from one the parser refused. */
    val hasBackchannelLogoutUri: Boolean,
    /** Whether any key under `shared-signals` was written. */
    val hasSharedSignals: Boolean,
    /** Where Security Event Tokens are pushed, null where none was written or the parser refused it. */
    val sharedSignalsEndpoint: URI?,
    /** Whether that endpoint was written, so that one missing is told from one the parser refused. */
    val hasSharedSignalsEndpoint: Boolean,
    /** The `Authorization` header sent with every push, null where none was written or the parser refused it. */
    val sharedSignalsAuthorizationHeader: String?,
    /**
     * The event types as written, each null where it named none a receiver may subscribe to; null where no list was
     * written, which subscribes to every one.
     */
    val sharedSignalsEvents: List<SecurityEventType?>?
)

@Singleton
class ReceiversConfigParser(
    @Inject private val parser: ConfigParser,
    @Inject private val templateResolver: ConfigTemplateResolver
) {
    fun parse(
        ctx: ConfigParsingContext,
        propertiesList: List<ReceiverConfigurationProperties>,
        rootUri: URI
    ): List<ParsedReceiver> {
        return propertiesList.map { properties ->
            parseReceiver(ctx, properties, rootUri)
        }
    }

    private fun parseReceiver(
        ctx: ConfigParsingContext,
        properties: ReceiverConfigurationProperties,
        rootUri: URI
    ): ParsedReceiver {
        val configKeyPrefix = "$RECEIVERS_KEY.${properties.id}"

        val callbacks = properties.callbacks?.mapIndexed { index, callback ->
            ctx.parse { parser.convertToEnum<Callback>("$configKeyPrefix.callbacks[$index]", callback) }
        }

        // A receiver belongs to no single client, so `urls.root` is the one variable it resolves, and it is a server
        // this one calls, so it is reached over HTTP.
        val url = properties.url?.let { unresolved ->
            ctx.parse {
                val resolved = templateResolver.resolveAbsoluteUrl(
                    unresolved, mapOf("urls.root" to rootUri.toString()), "$configKeyPrefix.url", HTTP_SCHEMES
                )
                UriBuilder.of(resolved).build()
            }
        }

        // Posted to over TLS alone, since a logout token names a person and their session.
        val backchannelLogoutUri = properties.backchannelLogout?.uri?.let { unresolved ->
            ctx.parse {
                templateResolver.resolveHttpsUrl(
                    unresolved, mapOf("urls.root" to rootUri.toString()), "$configKeyPrefix.backchannel-logout.uri"
                )
            }
        }

        val secret = ctx.parse {
            parser.getString(properties, "$configKeyPrefix.secret", ReceiverConfigurationProperties::secret)
        }

        // Pushed to over TLS alone, as RFC 8935 §5.3 requires.
        val sharedSignals = properties.sharedSignals
        val sharedSignalsEndpoint = sharedSignals?.endpoint?.let { unresolved ->
            ctx.parse {
                templateResolver.resolveHttpsUrl(
                    unresolved, mapOf("urls.root" to rootUri.toString()), "$configKeyPrefix.shared-signals.endpoint"
                )
            }
        }
        val sharedSignalsAuthorizationHeader = sharedSignals?.let {
            ctx.parse {
                parser.getString(
                    it, "$configKeyPrefix.shared-signals.authorization-header",
                    ReceiverConfigurationProperties.SharedSignalsConfig::authorizationHeader
                )
            }
        }
        val sharedSignalsEvents = sharedSignals?.events?.mapIndexed { index, uri ->
            ctx.parse { parseSubscribableEventType("$configKeyPrefix.shared-signals.events[$index]", uri) }
        }

        return ParsedReceiver(
            id = properties.id,
            url = url,
            hasUrl = properties.url != null,
            secret = secret,
            hasSecret = properties.secret != null,
            callbacks = callbacks,
            backchannelLogoutUri = backchannelLogoutUri,
            hasBackchannelLogoutUri = properties.backchannelLogout?.uri != null,
            hasSharedSignals = sharedSignals != null && (
                sharedSignals.endpoint != null || sharedSignals.authorizationHeader != null ||
                    sharedSignals.events != null
                ),
            sharedSignalsEndpoint = sharedSignalsEndpoint,
            hasSharedSignalsEndpoint = sharedSignals?.endpoint != null,
            sharedSignalsAuthorizationHeader = sharedSignalsAuthorizationHeader,
            sharedSignalsEvents = sharedSignalsEvents
        )
    }

    /**
     * The event type [uri] names, refused under `config.receiver.shared_signals.events.invalid` where it names none
     * this server emits, or one a client asks for rather than subscribes to.
     */
    private fun parseSubscribableEventType(key: String, uri: String): SecurityEventType =
        SecurityEventType.ofUriOrNull(uri)?.takeIf(SecurityEventType::subscribable)
            ?: throw configExceptionOf(
                key, "config.receiver.shared_signals.events.invalid",
                "eventTypes" to SecurityEventType.subscribableTypes.joinToString(", ") { it.uri }
            )

    private companion object {
        val HTTP_SCHEMES = listOf("http", "https")
    }
}
