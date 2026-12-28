package com.sympauthy.config.ssl

import com.sympauthy.config.ConfigParser
import com.sympauthy.config.WrittenConfigurationKeys
import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.platform.ssl.TestCertificates.certificateOf
import com.sympauthy.platform.ssl.TestCertificates.certificatePem
import com.sympauthy.platform.ssl.TestCertificates.ecKeyPair
import com.sympauthy.platform.ssl.TestCertificates.ed25519KeyPair
import com.sympauthy.platform.ssl.TestCertificates.pkcs8Pem
import com.sympauthy.platform.ssl.TestCertificates.rsaKeyPair
import com.sympauthy.platform.ssl.TestCertificates.traditionalPem
import com.sympauthy.platform.ssl.isKeyOf
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.security.KeyPair
import java.security.PrivateKey
import java.time.Duration

class SslConfigFactoryTest {

    @TempDir
    lateinit var directory: Path

    private fun provide(
        certificatePath: String? = null,
        keyPath: String? = null,
        refreshInterval: String? = "1h",
        deploymentKeys: Set<String> = emptySet(),
        termination: String? = "server"
    ): SslConfig {
        val written = mockk<WrittenConfigurationKeys> {
            every { underDeploymentFiles("server.ssl.") } returns deploymentKeys
        }
        val properties = mockk<SslConfigurationProperties> {
            every { this@mockk.termination } returns termination
            every { this@mockk.certificatePath } returns certificatePath
            every { this@mockk.keyPath } returns keyPath
            every { this@mockk.refreshInterval } returns refreshInterval
        }
        return SslConfigFactory(SslConfigParser(ConfigParser()), SslConfigValidator(), written)
            .provideSslConfig(properties)
    }

    private fun SslConfig.errors(): List<Pair<String, String>> =
        assertInstanceOf(DisabledSslConfig::class.java, this).configurationErrors!!
            .filterIsInstance<ConfigurationException>()
            .map { it.key to it.messageId }

    private fun file(name: String, content: String): String =
        Files.writeString(directory.resolve(name), content).toString()

    /**
     * The paths of a certificate for a new key pair, and of [encode]'s encoding of its key.
     */
    private fun pair(
        keyPair: KeyPair = rsaKeyPair(),
        encode: (PrivateKey) -> String = { traditionalPem(it) }
    ): Pair<String, String> =
        file("tls.crt", certificatePem(certificateOf(keyPair))) to file("tls.key", encode(keyPair.private))

    @Test
    fun `provideSslConfig - Answer plain HTTP where TLS ends at a proxy or nowhere, the shipped interval accepted`() {
        listOf("proxy" to TlsTermination.PROXY, "none" to TlsTermination.NONE).forEach { (written, termination) ->
            val config = assertInstanceOf(EnabledSslConfig::class.java, provide(termination = written))

            assertEquals(termination, config.termination)
            assertNull(config.https)
            assertFalse(config.isHttps)
        }
    }

    @Test
    fun `provideSslConfig - Refuse only each certificate key written where TLS ends at a proxy or nowhere`() {
        val missing = directory.resolve("missing.pem").toString()
        listOf("proxy", "none").forEach { termination ->
            val config = provide(
                certificatePath = missing,
                keyPath = missing,
                refreshInterval = "0s",
                deploymentKeys = setOf(
                    "server.ssl.certificatePath", "server.ssl.key-path", "server.ssl.refresh-interval"
                ),
                termination = termination
            )

            assertEquals(
                listOf(
                    "server.ssl.certificatePath" to "config.server.ssl.certificate_path.unnecessary",
                    "server.ssl.key-path" to "config.server.ssl.key_path.unnecessary",
                    "server.ssl.refresh-interval" to "config.server.ssl.refresh_interval.unnecessary"
                ),
                config.errors(),
                termination
            )
            assertFalse(config.isHttps)
            assertNull(config.certificatePair)
        }
    }

    @Test
    fun `provideSslConfig - Refuse a lone certificate path where TLS ends at a proxy, without reading it`() {
        val config = provide(
            certificatePath = directory.resolve("missing.pem").toString(),
            deploymentKeys = setOf("server.ssl.certificate-path"),
            termination = "proxy"
        )

        assertEquals(
            listOf("server.ssl.certificate-path" to "config.server.ssl.certificate_path.unnecessary"),
            config.errors()
        )
    }

    @Test
    fun `provideSslConfig - Require both paths where TLS ends at the server, a refresh interval written or not`() {
        listOf(emptySet(), setOf("server.ssl.refresh-interval")).forEach { deploymentKeys ->
            val config = provide(refreshInterval = "30m", deploymentKeys = deploymentKeys)

            assertEquals(
                listOf(
                    "server.ssl.certificate-path" to "config.missing",
                    "server.ssl.key-path" to "config.missing"
                ),
                config.errors()
            )
            assertTrue(config.isHttps)
            assertNull(config.certificatePair)
        }
    }

    @Test
    fun `provideSslConfig - Require the refresh interval beside both paths where no default is shipped`() {
        val config = provide(refreshInterval = null)

        assertEquals(
            listOf(
                "server.ssl.certificate-path" to "config.missing",
                "server.ssl.key-path" to "config.missing",
                "server.ssl.refresh-interval" to "config.missing"
            ),
            config.errors()
        )
    }

    @Test
    fun `provideSslConfig - Read a refused or missing termination as TLS ending at the server`() {
        listOf("nowhere" to "config.invalid_enum_value", null to "config.missing").forEach { (written, messageId) ->
            val config = provide(termination = written)

            assertEquals(
                listOf(
                    "server.ssl.termination" to messageId,
                    "server.ssl.certificate-path" to "config.missing",
                    "server.ssl.key-path" to "config.missing"
                ),
                config.errors()
            )
            assertEquals(TlsTermination.SERVER, config.termination)
            assertTrue(config.isHttps)
        }
    }

    @Test
    fun `provideSslConfig - Serve an RSA key in PKCS#1 or PKCS#8, and an ECDSA key in SEC 1 or PKCS#8`() {
        listOf(rsaKeyPair(), ecKeyPair(), ecKeyPair("secp384r1"), ecKeyPair("secp521r1")).forEach { keyPair ->
            listOf<(PrivateKey) -> String>({ traditionalPem(it) }, { pkcs8Pem(it) }).forEach { encode ->
                val (certificatePath, keyPath) = pair(keyPair, encode)

                val https = assertInstanceOf(
                    EnabledSslConfig::class.java, provide(certificatePath, keyPath, "10s")
                ).https!!

                assertEquals(certificatePath, https.certificatePath)
                assertEquals(keyPath, https.keyPath)
                assertEquals(Duration.ofSeconds(10), https.refreshInterval)
                assertTrue(https.certificatePair.key.isKeyOf(https.certificatePair.certificate))
                assertEquals(keyPair.public, https.certificatePair.certificate.publicKey)
            }
        }
    }

    @Test
    fun `provideSslConfig - Refuse a path written without the other, HTTPS still on`() {
        val (certificatePath, keyPath) = pair()

        val certificateAlone = provide(certificatePath = certificatePath)
        val keyAlone = provide(keyPath = keyPath)

        assertEquals(listOf("server.ssl.key-path" to "config.missing"), certificateAlone.errors())
        assertEquals(listOf("server.ssl.certificate-path" to "config.missing"), keyAlone.errors())
        assertTrue(certificateAlone.isHttps)
        assertTrue(keyAlone.isHttps)
        assertNull(certificateAlone.certificatePair)
        assertNull(keyAlone.certificatePair)
    }

    @Test
    fun `provideSslConfig - Refuse an absent refresh interval while HTTPS is on`() {
        val (certificatePath, keyPath) = pair()

        val config = provide(certificatePath, keyPath, refreshInterval = null)

        assertEquals(listOf("server.ssl.refresh-interval" to "config.missing"), config.errors())
    }

    @Test
    fun `provideSslConfig - Serve the configured pair while the refresh interval is refused`() {
        val (certificatePath, keyPath) = pair()

        val config = provide(certificatePath, keyPath, refreshInterval = "0s")

        assertEquals(listOf("server.ssl.refresh-interval" to "config.duration.not_positive"), config.errors())
        assertTrue(config.isHttps)
        assertNotNull(config.certificatePair)
    }

    @Test
    fun `provideSslConfig - Refuse a missing file, and a path that is not a file, against its key`() {
        val (certificatePath, keyPath) = pair()
        val missing = directory.resolve("missing.pem").toString()

        assertEquals(listOf("server.ssl.certificate-path" to "config.server.ssl.not_found"),
            provide(missing, keyPath).errors())
        assertEquals(listOf("server.ssl.key-path" to "config.server.ssl.not_found"),
            provide(certificatePath, missing).errors())
        assertEquals(listOf("server.ssl.certificate-path" to "config.server.ssl.unreadable"),
            provide(directory.toString(), keyPath).errors())
        assertEquals(listOf("server.ssl.key-path" to "config.server.ssl.unreadable"),
            provide(certificatePath, directory.toString()).errors())
    }

    @Test
    fun `provideSslConfig - Refuse a certificate file holding no certificate`() {
        val (_, keyPath) = pair()

        val config = provide(keyPath, keyPath)

        assertEquals(listOf("server.ssl.certificate-path" to "config.server.ssl.invalid_certificate"), config.errors())
        assertNull(config.certificatePair)
    }

    @Test
    fun `provideSslConfig - Refuse a key that is Ed25519, encrypted, RSA under 2048 bits or on another curve`() {
        listOf<Pair<KeyPair, (PrivateKey) -> String>>(
            ed25519KeyPair() to { pkcs8Pem(it) },
            rsaKeyPair() to { traditionalPem(it, encrypted = true) },
            rsaKeyPair(1024) to { pkcs8Pem(it) },
            ecKeyPair("secp256k1") to { traditionalPem(it) }
        ).forEach { (keyPair, encode) ->
            val certificatePath = file("tls.crt", certificatePem(certificateOf(rsaKeyPair())))
            val keyPath = file("tls.key", encode(keyPair.private))

            assertEquals(listOf("server.ssl.key-path" to "config.server.ssl.invalid_key"),
                provide(certificatePath, keyPath).errors())
        }
    }

    @Test
    fun `provideSslConfig - Refuse a key file holding two keys, or none`() {
        val keyPair = rsaKeyPair()
        val certificatePath = file("tls.crt", certificatePem(certificateOf(keyPair)))
        val twoKeys = file("two.key", pkcs8Pem(keyPair.private) + pkcs8Pem(rsaKeyPair().private))
        val noKey = file("none.key", certificatePem(certificateOf(keyPair)))

        assertEquals(listOf("server.ssl.key-path" to "config.server.ssl.invalid_key"),
            provide(certificatePath, twoKeys).errors())
        assertEquals(listOf("server.ssl.key-path" to "config.server.ssl.invalid_key"),
            provide(certificatePath, noKey).errors())
    }

    @Test
    fun `provideSslConfig - Refuse the key of another certificate`() {
        val certificatePath = file("tls.crt", certificatePem(certificateOf(rsaKeyPair())))
        val keyPath = file("tls.key", pkcs8Pem(rsaKeyPair().private))

        assertEquals(listOf("server.ssl.key-path" to "config.server.ssl.key_mismatch"),
            provide(certificatePath, keyPath).errors())
    }

    @Test
    fun `provideSslConfig - Refuse a chain whose certificate is not followed by the one that issued it, or repeats`() {
        val keyPair = rsaKeyPair()
        val leaf = certificateOf(keyPair, subject = "CN=localhost", issuer = "CN=Intermediate")
        val root = certificateOf(rsaKeyPair(), subject = "CN=Root")
        val intermediate = certificateOf(rsaKeyPair(), subject = "CN=Intermediate", issuer = "CN=Root")
        val keyPath = file("tls.key", pkcs8Pem(keyPair.private))

        listOf(listOf(leaf, root, intermediate), listOf(leaf, intermediate, intermediate)).forEach { chain ->
            val certificatePath = file("tls.crt", certificatePem(*chain.toTypedArray()))

            assertEquals(listOf("server.ssl.certificate-path" to "config.server.ssl.invalid_certificate"),
                provide(certificatePath, keyPath).errors())
        }
        val ordered = file("tls.crt", certificatePem(leaf, intermediate, root))
        assertInstanceOf(EnabledSslConfig::class.java, provide(ordered, keyPath))
    }

    @Test
    fun `provideSslConfig - Refuse a file under a directory that cannot be entered as unreadable`() {
        val (certificatePath, keyPath) = pair()
        val closed = Files.createDirectory(directory.resolve("closed"))
        val hidden = Files.copy(Path.of(keyPath), closed.resolve("tls.key")).toString()
        Files.setPosixFilePermissions(closed, emptySet())
        try {
            assumeFalse(Files.isReadable(closed), "the test runs as a user every directory is open to")

            assertEquals(listOf("server.ssl.key-path" to "config.server.ssl.unreadable"),
                provide(certificatePath, hidden).errors())
        } finally {
            Files.setPosixFilePermissions(closed, PosixFilePermissions.fromString("rwx------"))
        }
    }

    @Test
    fun `provideSslConfig - Report both files refused at once`() {
        val missing = directory.resolve("missing.pem").toString()

        assertEquals(
            listOf(
                "server.ssl.certificate-path" to "config.server.ssl.not_found",
                "server.ssl.key-path" to "config.server.ssl.not_found"
            ),
            provide(missing, missing).errors()
        )
    }
}
