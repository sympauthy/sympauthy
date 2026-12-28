package com.sympauthy.platform.ssl

import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.config.ssl.DisabledSslConfig
import com.sympauthy.config.ssl.EnabledSslConfig
import com.sympauthy.config.ssl.HttpsConfig
import com.sympauthy.config.ssl.SslConfig
import com.sympauthy.config.ssl.TlsTermination
import io.micronaut.http.netty.NettySslContextBuilder
import io.micronaut.http.server.HttpServerConfiguration
import io.mockk.every
import io.mockk.mockk
import io.netty.buffer.ByteBufAllocator
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.util.Optional

class ConfiguredServerSslBuilderTest {

    private fun builder(config: SslConfig = EnabledSslConfig(TlsTermination.SERVER, https()), port: Int? = null) =
        ConfiguredServerSslBuilder(
            config,
            mockk<HttpServerConfiguration> { every { this@mockk.port } returns Optional.ofNullable(port) }
        )

    private fun https() = HttpsConfig("tls.crt", "tls.key", Duration.ofHours(1), CertificatePair.selfSigned())

    @Test
    fun `getSslConfiguration - Answer HTTPS on the server's own port, with the certificate the provider publishes`() {
        val configuration = builder(port = 9443).sslConfiguration

        assertTrue(configuration.isEnabled)
        assertEquals(9443, configuration.port)
        assertEquals(ServerCertificateProvider.NAME, configuration.keyName)
    }

    @Test
    fun `getSslConfiguration - Answer HTTPS on the default port where none is configured`() {
        assertEquals(HttpServerConfiguration.DEFAULT_PORT, builder().sslConfiguration.port)
    }

    @Test
    fun `getSslConfiguration - Answer HTTPS where TLS ends at the server and the configuration is refused`() {
        val refused = DisabledSslConfig(
            listOf(configExceptionOf("server.ssl.certificate-path", "config.missing")),
            termination = TlsTermination.SERVER,
            certificatePair = null
        )

        assertTrue(builder(refused).sslConfiguration.isEnabled)
    }

    @Test
    fun `getSslConfiguration - Leave HTTPS off where TLS ends at a proxy or nowhere`() {
        listOf(TlsTermination.PROXY, TlsTermination.NONE).forEach { termination ->
            assertFalse(builder(EnabledSslConfig(termination, https = null)).sslConfiguration.isEnabled)
        }
    }

    @Test
    fun `getSslConfiguration - Build a context the JDK engine accepts, offering only the versions and suites fixed`() {
        val configuration = builder().sslConfiguration
        val context = NettySslContextBuilder(true)
            .openssl(false)
            .keyStore(CertificatePair.selfSigned().toKeyStore())
            .keyPassword(configuration.key.password.orElse(null))
            .ciphers(configuration.ciphers.get().toList(), false)
            .protocols(configuration.protocols.get().toList())
            .buildTcp()

        val engine = context.newEngine(ByteBufAllocator.DEFAULT)

        assertEquals(ConfiguredServerSslBuilder.PROTOCOLS.toSet(), engine.enabledProtocols.toSet())
        assertEquals(ConfiguredServerSslBuilder.CIPHER_SUITES.toSet(), engine.enabledCipherSuites.toSet())
    }
}
