package com.sympauthy.config.urls

import com.sympauthy.config.Config
import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.config.exception.InvalidConfigException
import com.sympauthy.platform.hasLocalHost
import io.micronaut.http.uri.UriBuilder
import java.net.URI

sealed class UrlsConfig(
    configurationErrors: List<ConfigurationException>? = null
) : Config(configurationErrors)

data class EnabledUrlsConfig(
    val root: URI
) : UrlsConfig() {

    /**
     * Whether the [root] has a local host, which nothing on the internet reaches.
     */
    val isRootLocal: Boolean = root.hasLocalHost()
}

/**
 * A configuration refused, holding the [root] where it was read and then refused, as an `http` root is where TLS ends
 * at the server or at a proxy.
 */
class DisabledUrlsConfig(
    configurationErrors: List<ConfigurationException>,
    val root: URI? = null
) : UrlsConfig(configurationErrors)

fun UrlsConfig.getOrNull(): EnabledUrlsConfig? {
    return when (this) {
        is EnabledUrlsConfig -> this
        is DisabledUrlsConfig -> null
    }
}

/**
 * The root as it was read, whether or not it was refused, or null where it could not be read: what a URL written
 * against the root is resolved against while the configuration is checked, so that an error of its own is reported
 * beside the root's.
 */
fun UrlsConfig.rootOrNull(): URI? {
    return when (this) {
        is EnabledUrlsConfig -> root
        is DisabledUrlsConfig -> root
    }
}

fun UrlsConfig.orThrow(): EnabledUrlsConfig {
    return this.getOrNull() ?: throw InvalidConfigException()
}

fun UrlsConfig.buildUponRoot(): UriBuilder {
    return UriBuilder.of(orThrow().root)
}

/**
 * Return an [UriBuilder] configured with:
 * - the root URI
 * - appended with the provided [path]
 *
 * Path variables will be replaced by their values if they are provided in the [pathParams] pairs.
 */
fun EnabledUrlsConfig.getUri(path: String, vararg pathParams: Pair<String, String>): URI {
    val replacedPath = pathParams.fold(path) { acc, (pathParam, value) ->
        acc.replace("{${pathParam}}", value)
    }
    return buildUponRoot()
        .path(replacedPath)
        .build()
}
