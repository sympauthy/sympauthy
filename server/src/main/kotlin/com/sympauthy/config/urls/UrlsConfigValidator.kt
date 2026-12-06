package com.sympauthy.config.urls

import com.sympauthy.config.ConfigParsingContext
import jakarta.inject.Singleton

@Singleton
class UrlsConfigValidator {
    fun validate(
        ctx: ConfigParsingContext,
        parsed: ParsedUrlsConfig
    ) {
        // No additional validation beyond parsing for UrlsConfig.
        // The URI is validated as absolute during parsing by ConfigParser.getAbsoluteUriOrThrow.
    }
}
