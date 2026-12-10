package com.sympauthy.config

import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.platform.toAbsoluteUri
import io.micronaut.http.exceptions.UriSyntaxException
import io.micronaut.http.uri.UriBuilder
import jakarta.inject.Singleton
import java.net.URI

/**
 * Resolves `${key}` placeholders in configuration strings using a provided context map.
 * Uses FreeMarker-style syntax for consistency with other templating in the project.
 */
@Singleton
class ConfigTemplateResolver {

    private val templateRegex = Regex("""\$\{([^}]+)}""")

    /**
     * Substitute every `${key}` placeholder in [value] with the entry [context] holds under that
     * key, and return the result. A [value] with no placeholder in it is returned unchanged.
     *
     * A placeholder naming a key [context] does not hold is a mistake in the deployment's file, so
     * it throws a `ConfigurationException` with the code `config.unknown_template`, reported
     * against [configKey] and listing the keys that were available.
     */
    fun resolve(value: String, context: Map<String, String>, configKey: String): String {
        return templateRegex.replace(value) { match ->
            val key = match.groupValues[1]
            context[key] ?: throw configExceptionOf(
                configKey, "config.unknown_template",
                "template" to key,
                "knownTemplates" to context.keys.joinToString(", ")
            )
        }
    }

    /**
     * Substitute the placeholders in [value] as [resolve] does, and return the result as written, once it is an
     * absolute URL.
     *
     * With [authorizedSchemes] null, any scheme is accepted, with or without a host, as a client may name an app of
     * its own as `myapp://account`. Otherwise the URL must be of one of [authorizedSchemes] and name a host, as a
     * server this server calls must. Anything else, a URL that does not parse included, throws a
     * `ConfigurationException` with the code `config.invalid_url`, reported against [configKey].
     */
    fun resolveAbsoluteUrl(
        value: String,
        context: Map<String, String>,
        configKey: String,
        authorizedSchemes: List<String>? = null
    ): String = resolveChecked(value, context, configKey, "config.invalid_url") { resolved ->
        val absolute = if (authorizedSchemes == null) {
            !UriBuilder.of(resolved).build().scheme.isNullOrBlank()
        } else {
            resolved.toAbsoluteUri(authorizedSchemes) != null
        }
        resolved.takeIf { absolute }
    }

    /**
     * Substitute the placeholders in [value] as [resolve] does, and return the result once it is an absolute
     * `https` URL naming a host and carrying no fragment.
     *
     * Anything else, a URL that does not parse included, throws a `ConfigurationException` with the code
     * `config.invalid_https_url`, reported against [configKey].
     */
    fun resolveHttpsUrl(value: String, context: Map<String, String>, configKey: String): URI =
        resolveChecked(value, context, configKey, "config.invalid_https_url") { resolved ->
            resolved.toAbsoluteUri(listOf("https"))?.takeIf { it.rawFragment == null }
        }

    /**
     * Substitute the placeholders in [value] as [resolve] does, and return what [check] makes of the result, throwing
     * a `ConfigurationException` with [errorCode] against [configKey] where it answers null or the result does not
     * parse as a URL.
     */
    private inline fun <T : Any> resolveChecked(
        value: String,
        context: Map<String, String>,
        configKey: String,
        errorCode: String,
        check: (String) -> T?
    ): T {
        val resolved = resolve(value, context, configKey)
        val checked = try {
            check(resolved)
        } catch (_: UriSyntaxException) {
            null
        }
        return checked ?: throw configExceptionOf(configKey, errorCode)
    }
}
