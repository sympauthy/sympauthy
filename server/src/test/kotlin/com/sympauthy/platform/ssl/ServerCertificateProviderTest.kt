package com.sympauthy.platform.ssl

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.sympauthy.config.ConfigParser
import com.sympauthy.config.ConfigReadiness
import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.config.ssl.DisabledSslConfig
import com.sympauthy.config.ssl.EnabledSslConfig
import com.sympauthy.config.ssl.HttpsConfig
import com.sympauthy.config.ssl.SslConfig
import com.sympauthy.config.ssl.SslConfigParser
import com.sympauthy.config.ssl.SslConfigValidator
import com.sympauthy.config.ssl.TlsTermination
import com.sympauthy.platform.health.Condition
import com.sympauthy.platform.health.ConditionMonitor
import com.sympauthy.platform.server.BackgroundScope
import com.sympauthy.platform.ssl.CertificatePair.Companion.KEY_ALIAS
import com.sympauthy.platform.ssl.TestCertificates.certificateOf
import com.sympauthy.platform.ssl.TestCertificates.certificatePem
import com.sympauthy.platform.ssl.TestCertificates.pkcs8Pem
import com.sympauthy.platform.ssl.TestCertificates.rsaKeyPair
import io.micronaut.context.StaticMessageSource
import io.mockk.coEvery
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.reactivex.rxjava3.core.Flowable
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.io.TempDir
import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.Path
import java.security.cert.X509Certificate
import java.time.Duration
import java.time.Instant

@ExtendWith(MockKExtension::class)
class ServerCertificateProviderTest {

    @TempDir
    lateinit var directory: Path

    @MockK
    lateinit var configReadiness: ConfigReadiness

    private val conditionMonitor = ConditionMonitor()

    private val written = ListAppender<ILoggingEvent>()

    private val logger = LoggerFactory.getLogger(ServerCertificateProvider::class.java) as ch.qos.logback.classic.Logger

    private val certificatePath get() = directory.resolve("tls.crt")
    private val keyPath get() = directory.resolve("tls.key")

    @BeforeEach
    fun attach() {
        written.start()
        logger.addAppender(written)
        logger.level = Level.DEBUG
    }

    @AfterEach
    fun detach() {
        logger.detachAppender(written)
        logger.level = null
    }

    /**
     * A pair of a new key and a certificate of serial number [serial] for it, written where the configuration names
     * the files.
     */
    private fun writePair(serial: Long): CertificatePair {
        val keyPair = rsaKeyPair()
        val certificate = certificateOf(keyPair, serial)
        Files.writeString(certificatePath, certificatePem(certificate))
        Files.writeString(keyPath, pkcs8Pem(keyPair.private))
        return CertificatePair(listOf(certificate), keyPair.private)
    }

    private fun https(pair: CertificatePair) =
        HttpsConfig(certificatePath.toString(), keyPath.toString(), Duration.ofSeconds(10), pair)

    private fun provider(config: SslConfig) = ServerCertificateProvider(
        config,
        SslConfigParser(ConfigParser()),
        SslConfigValidator(),
        configReadiness,
        conditionMonitor,
        BackgroundScope(),
        StaticMessageSource()
    )

    private fun ServerCertificateProvider.publishedCertificate(): X509Certificate =
        Flowable.fromPublisher(getKeyStore()).blockingFirst().getCertificate(KEY_ALIAS) as X509Certificate

    @Test
    fun `getKeyStore - Publish the pair read at startup, at once`() {
        val pair = writePair(1)

        val provider = provider(EnabledSslConfig(TlsTermination.SERVER, https(pair)))

        assertEquals(pair.certificate, provider.publishedCertificate())
    }

    @Test
    fun `getKeyStore - Publish the pair read at startup while the configuration is refused for another reason`() {
        val pair = writePair(1)
        val config = DisabledSslConfig(
            listOf(configExceptionOf("server.ssl.refresh-interval", "config.duration.not_positive")),
            termination = TlsTermination.SERVER,
            certificatePair = pair
        )

        assertEquals(pair.certificate, provider(config).publishedCertificate())
    }

    @Test
    fun `getKeyStore - Publish a self-signed certificate where HTTPS is on and the files were refused`() {
        val config = DisabledSslConfig(
            listOf(configExceptionOf("server.ssl.key-path", "config.missing")),
            termination = TlsTermination.SERVER,
            certificatePair = null
        )

        val certificate = provider(config).publishedCertificate()

        assertEquals(certificate.subjectX500Principal, certificate.issuerX500Principal)
    }

    @Test
    fun `getKeyStore - Serve nothing where HTTPS is off`() {
        val provider = provider(EnabledSslConfig(TlsTermination.PROXY, https = null))

        assertNull(provider.served)
    }

    @Test
    fun `listDeclared - Declare the certificate while the configured one is served, not a self-signed one`() = runTest {
        val pair = writePair(1)
        val selfSigned = DisabledSslConfig(
            listOf(configExceptionOf("server.ssl.key-path", "config.missing")),
            termination = TlsTermination.SERVER,
            certificatePair = null
        )
        val configured = EnabledSslConfig(TlsTermination.SERVER, https(pair))

        assertEquals(listOf(Condition.Certificate), provider(configured).listDeclared())
        assertEquals(emptyList<Condition>(), provider(selfSigned).listDeclared())
        assertEquals(emptyList<Condition>(), provider(EnabledSslConfig(TlsTermination.PROXY, null)).listDeclared())
    }

    @Test
    fun `reload - Serve a renewed pair, and write its serial number at DEBUG`() = runTest {
        val https = https(writePair(1))
        val provider = provider(EnabledSslConfig(TlsTermination.SERVER, https))
        val renewed = writePair(0x2A)

        provider.reload(https)

        assertEquals(renewed.certificate, provider.publishedCertificate())
        val line = written.list.single { it.level == Level.DEBUG }.formattedMessage
        assertTrue(line.contains("2A"), line)
        assertFalse(conditionMonitor.isDegraded(Condition.Certificate))
    }

    @Test
    fun `reload - Publish nothing and write nothing where the files hold the pair served`() = runTest {
        val https = https(writePair(1))
        val provider = provider(EnabledSslConfig(TlsTermination.SERVER, https))
        val served = Flowable.fromPublisher(provider.getKeyStore()).blockingFirst()

        provider.reload(https)

        assertSame(served, Flowable.fromPublisher(provider.getKeyStore()).blockingFirst())
        assertTrue(written.list.isEmpty())
    }

    @Test
    fun `reload - Keep the pair served and degrade the certificate where the key is not the certificate's`() = runTest {
        val pair = writePair(1)
        val https = https(pair)
        val provider = provider(EnabledSslConfig(TlsTermination.SERVER, https))
        Files.writeString(keyPath, pkcs8Pem(rsaKeyPair().private))

        provider.reload(https)
        provider.reload(https)

        assertEquals(pair.certificate, provider.publishedCertificate())
        assertTrue(conditionMonitor.isDegraded(Condition.Certificate))
    }

    @Test
    fun `reload - Keep the pair served and degrade the certificate where the chain is out of order`() = runTest {
        val pair = writePair(1)
        val https = https(pair)
        val provider = provider(EnabledSslConfig(TlsTermination.SERVER, https))
        val keyPair = rsaKeyPair()
        val leaf = certificateOf(keyPair, 2, subject = "CN=localhost", issuer = "CN=Intermediate")
        Files.writeString(certificatePath, certificatePem(leaf, certificateOf(rsaKeyPair(), 3, subject = "CN=Root")))
        Files.writeString(keyPath, pkcs8Pem(keyPair.private))

        provider.reload(https)

        assertEquals(pair.certificate, provider.publishedCertificate())
        assertSame(pair, provider.served)
        assertTrue(conditionMonitor.isDegraded(Condition.Certificate))
    }

    @Test
    fun `reload - Start the quiet period once a matching pair is back`() = runTest {
        val https = https(writePair(1))
        val provider = provider(EnabledSslConfig(TlsTermination.SERVER, https))
        Files.delete(keyPath)
        provider.reload(https)
        val renewed = writePair(2)

        provider.reload(https)
        conditionMonitor.endQuietPeriods(Instant.now().plus(ConditionMonitor.QUIET_PERIOD))

        assertEquals(renewed.certificate, provider.publishedCertificate())
        assertFalse(conditionMonitor.isDegraded(Condition.Certificate))
    }

    @Test
    fun `reloadUntilStopped - Read nothing again while the configuration is refused`() = runTest {
        val pair = writePair(1)
        coEvery { configReadiness.getConfigurationErrors() } returns listOf(Exception())
        val provider = provider(EnabledSslConfig(TlsTermination.SERVER, https(pair)))
        writePair(2)

        provider.reloadUntilStopped()

        assertEquals(pair.certificate, provider.publishedCertificate())
        assertEquals(1, written.list.count { it.level == Level.WARN })
    }
}
