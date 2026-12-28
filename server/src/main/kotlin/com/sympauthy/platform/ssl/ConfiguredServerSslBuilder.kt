package com.sympauthy.platform.ssl

import com.sympauthy.config.ssl.SslConfig
import io.micronaut.http.server.HttpServerConfiguration
import io.micronaut.http.server.netty.ssl.ServerSslBuilder
import io.micronaut.http.ssl.ServerSslConfiguration
import io.netty.handler.ssl.SslContext
import jakarta.inject.Singleton
import java.util.Optional

/**
 * What the HTTP server's listener is built from: HTTPS on `micronaut.server.port` wherever TLS ends at the server,
 * as `server.ssl.termination` says, with the certificate [ServerCertificateProvider] publishes, and plain HTTP on
 * that port otherwise.
 *
 * It replaces what Micronaut builds from its own `micronaut.server.ssl` keys, which would move HTTPS to another
 * port and read the files only when the listener binds, before readiness can say anything about them.
 * `docs/design/ssl.md` is the design this implements.
 */
@Singleton
class ConfiguredServerSslBuilder(
    uncheckedSslConfig: SslConfig,
    serverConfiguration: HttpServerConfiguration
) : ServerSslBuilder {

    private val sslConfiguration = ServerSslConfiguration().apply {
        isEnabled = uncheckedSslConfig.isHttps
        port = serverConfiguration.port.orElse(HttpServerConfiguration.DEFAULT_PORT)
        keyName = ServerCertificateProvider.NAME
        key.setPassword(CertificatePair.KEY_STORE_PASSWORD)
        setProtocols(PROTOCOLS.toTypedArray())
        setCiphers(CIPHER_SUITES.toTypedArray())
        // The JDK's engine, whose names the suites above are spelled in, whatever else is on the classpath.
        isPreferOpenssl = false
    }

    override fun getSslConfiguration(): ServerSslConfiguration = sslConfiguration

    /**
     * Nothing: the listener builds its context from the key store [ServerCertificateProvider] publishes, every time it
     * publishes one, rather than from this.
     */
    override fun build(): Optional<SslContext> = Optional.empty()

    companion object {

        /**
         * The versions of TLS the server accepts.
         */
        val PROTOCOLS = listOf("TLSv1.3", "TLSv1.2")

        /**
         * The suites the server accepts: under TLS 1.3, the three RFC 8446 §9.1 names, and under TLS 1.2, the four
         * RFC 9325 §4.2 recommends, which cover a certificate with an RSA key and one with an ECDSA key.
         */
        val CIPHER_SUITES = listOf(
            "TLS_AES_128_GCM_SHA256",
            "TLS_AES_256_GCM_SHA384",
            "TLS_CHACHA20_POLY1305_SHA256",
            "TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256",
            "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256",
            "TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384",
            "TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384"
        )
    }
}
