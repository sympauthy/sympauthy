package com.sympauthy.config.ssl

import com.sympauthy.config.ssl.SslConfigurationProperties.Companion.SSL_KEY
import io.micronaut.context.annotation.ConfigurationProperties
import io.micronaut.core.annotation.Nullable

@ConfigurationProperties(SSL_KEY)
interface SslConfigurationProperties {

    /**
     * Where TLS ends: at the server, at a proxy, or nowhere.
     */
    @get:Nullable
    val termination: String?

    /**
     * The path of a PEM file holding the certificate, followed by the intermediate certificates of its chain.
     */
    @get:Nullable
    val certificatePath: String?

    /**
     * The path of a PEM file holding the certificate's private key.
     */
    @get:Nullable
    val keyPath: String?

    @get:Nullable
    val refreshInterval: String?

    companion object {
        const val SSL_KEY = "server.ssl"
        const val TERMINATION_KEY = "$SSL_KEY.termination"
        const val CERTIFICATE_PATH_KEY = "$SSL_KEY.certificate-path"
        const val KEY_PATH_KEY = "$SSL_KEY.key-path"
        const val REFRESH_INTERVAL_KEY = "$SSL_KEY.refresh-interval"
    }
}
