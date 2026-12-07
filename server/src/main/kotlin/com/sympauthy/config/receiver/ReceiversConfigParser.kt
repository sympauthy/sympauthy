package com.sympauthy.config.receiver

import com.sympauthy.business.receiver.Callback
import com.sympauthy.config.ConfigParser
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.ConfigTemplateResolver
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

        val secret = ctx.parse {
            parser.getString(properties, "$configKeyPrefix.secret", ReceiverConfigurationProperties::secret)
        }

        return ParsedReceiver(
            id = properties.id,
            url = url,
            hasUrl = properties.url != null,
            secret = secret,
            hasSecret = properties.secret != null,
            callbacks = callbacks
        )
    }

    private companion object {
        val HTTP_SCHEMES = listOf("http", "https")
    }
}
