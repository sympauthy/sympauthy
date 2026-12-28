package com.sympauthy.config.urls

import com.sympauthy.config.ConfigParser
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.urls.UrlsConfigurationProperties.Companion.ROOT_KEY
import jakarta.inject.Singleton
import java.net.URI

data class ParsedUrlsConfig(
    val root: URI?
)

@Singleton
class UrlsConfigParser(
    private val parser: ConfigParser
) {
    fun parse(
        ctx: ConfigParsingContext,
        properties: UrlsConfigurationProperties
    ): ParsedUrlsConfig {
        val root = ctx.parse {
            parser.getAbsoluteUriOrThrow(properties, ROOT_KEY, UrlsConfigurationProperties::root)
        }
        return ParsedUrlsConfig(root = root)
    }
}
