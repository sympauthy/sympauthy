package com.sympauthy.config.urls

import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.config.ssl.TlsTermination
import com.sympauthy.config.urls.UrlsConfigurationProperties.Companion.ROOT_KEY
import jakarta.inject.Singleton

@Singleton
class UrlsConfigValidator {

    /**
     * Refuse a root that is not `https` under `config.urls.root_not_https`, unless TLS ends nowhere, as
     * [termination] says.
     */
    fun validate(
        ctx: ConfigParsingContext,
        parsed: ParsedUrlsConfig,
        termination: TlsTermination
    ) {
        val root = parsed.root ?: return
        if (termination != TlsTermination.NONE && root.scheme != HTTPS) {
            ctx.addError(configExceptionOf(ROOT_KEY, "config.urls.root_not_https", "root" to root.toString()))
        }
    }

    private companion object {
        const val HTTPS = "https"
    }
}
