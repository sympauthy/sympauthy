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

class DisabledUrlsConfig(
    configurationErrors: List<ConfigurationException>
) : UrlsConfig(configurationErrors)

fun UrlsConfig.getOrNull(): EnabledUrlsConfig? {
    return when (this) {
        is EnabledUrlsConfig -> this
        is DisabledUrlsConfig -> null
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
