package com.sympauthy.config.receiver

import com.sympauthy.business.receiver.Callback
import com.sympauthy.config.ConfigParser
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.ConfigTemplateResolver
import com.sympauthy.config.receiver.ReceiverConfigurationProperties.Companion.RECEIVERS_KEY
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.net.URI

data class ParsedReceiver(
    val id: String,
    val url: URI?,
    val secret: String?,
    /**
     * The callbacks as written, each null where it named none the server makes; null where no list was written.
     */
    val callbacks: List<Callback?>?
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
        // What a receiver needs to be reached is required only by a callback that reaches it with it.
        val authorization = callbacks?.contains(Callback.AUTHORIZATION) == true

        // A receiver belongs to no single client, so `urls.root` is the one variable it resolves.
        val url = ctx.parse {
            val unresolved = if (authorization) {
                parser.getOrThrow(properties, "$configKeyPrefix.url", ReceiverConfigurationProperties::url)
            } else {
                properties.url
            }
            unresolved?.let {
                val resolved = templateResolver.resolve(
                    it, mapOf("urls.root" to rootUri.toString()), "$configKeyPrefix.url"
                )
                parser.getAbsoluteUriOrThrow(resolved, "$configKeyPrefix.url") { value -> value }
            }
        }

        val secret = ctx.parse {
            if (authorization) {
                parser.getStringOrThrow(properties, "$configKeyPrefix.secret", ReceiverConfigurationProperties::secret)
            } else {
                parser.getString(properties, "$configKeyPrefix.secret", ReceiverConfigurationProperties::secret)
            }
        }

        return ParsedReceiver(
            id = properties.id,
            url = url,
            secret = secret,
            callbacks = callbacks
        )
    }
}
