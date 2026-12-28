package com.sympauthy.it.feature

import com.github.dockerjava.api.model.AccessMode
import com.github.dockerjava.api.model.Volume
import com.github.dockerjava.api.model.VolumesFrom
import com.nimbusds.jose.util.JSONObjectUtils
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.it.SympauthyImage
import com.sympauthy.it.await
import com.sympauthy.testcontainers.SympauthyContainer
import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.DERBitString
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Certificate
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.Extensions
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.asn1.x509.Time
import org.bouncycastle.asn1.x509.V3TBSCertificateGenerator
import org.bouncycastle.util.io.pem.PemObject
import org.bouncycastle.util.io.pem.PemWriter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.wait.strategy.Wait
import org.testcontainers.images.builder.Transferable
import org.testcontainers.utility.DockerImageName
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.StringWriter
import java.math.BigInteger
import java.net.URI
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.Date
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import kotlin.concurrent.thread

/**
 * Feature scenario — **a certificate cert-manager renews is picked up while the server runs, and its reverse proxy
 * never loses it.**
 *
 * The certificate and its key are mounted from a directory laid out as the kubelet mounts a Secret: each file a link
 * through `..data` to a timestamped directory. The scenario renews them as cert-manager does under its default
 * `rotationPolicy: Always` — a new key and a new certificate from the same authority — and replaces them as the
 * kubelet does: a new timestamped directory written, `..data` swapped onto it in one rename, the old one deleted.
 *
 * Throughout, a proxy trusting that authority alone, and checking the host name, sends requests over one connection
 * kept alive and opens new ones. Every request is answered; the connection kept alive keeps the certificate it was
 * opened with; a new one is presented each renewed certificate within the refresh interval; and `certificate`
 * stays `UP`, so no renewal was read as a key that is not its certificate's.
 *
 * No unit test reaches this: the files are swapped under a running native image, and what is proved is that the TLS
 * it serves follows them without a connection lost.
 *
 * Source: [#934](https://github.com/sympauthy/sympauthy/issues/934), and `docs/design/ssl.md`.
 */
@Tag("feature")
class CertificateRotationFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "keeps answering its proxy while cert-manager renews its certificate on {0}")
    @EnumSource(Database::class)
    fun keepsAnsweringItsProxyWhileCertManagerRenewsItsCertificate(database: Database) {
        val authority = Authority()
        SecretVolume().use { secret ->
            secret.write(authority.issue(serial = 1))
            withRotatedContainer(database, authority, secret)
        }
    }

    private fun withRotatedContainer(database: Database, authority: Authority, secret: SecretVolume) =
        withCustomContainer(
            database,
            build = { fixture, (registry) ->
                container(
                    fixture, config(registry) and ADMIN_TURNED_OFF and TLS, registry,
                    sympauthy = HttpsIssuerContainer()
                )
                    .withCreateContainerCmdModifier { command ->
                        command.hostConfig!!.withVolumesFrom(VolumesFrom(secret.containerId, AccessMode.ro))
                    }
                    .waitingFor(
                        Wait.forHttps(READINESS_PATH)
                            .forPort(SympauthyContainer.SYMPAUTHY_PORT)
                            .allowInsecure()
                            .forStatusCode(200)
                            .withStartupTimeout(Duration.ofSeconds(120))
                    )
            },
        ) { sympauthy, _ ->
            val proxy = Proxy(authority, sympauthy.host, URI(sympauthy.baseUrl).port)
            proxy.use {
                assertEquals(1L, proxy.openedSerial(), "the configured certificate is served")
                for (serial in 2L..ROTATIONS + 1) {
                    secret.write(authority.issue(serial))
                    await({ "the certificate of serial $serial is served to a new connection" }) {
                        proxy.openedSerial() == serial
                    }
                }
            }

            assertEquals(emptyList<String>(), proxy.failures, "every request of the proxy is answered")
            assertTrue(proxy.keptAliveAnswers.get() > ROTATIONS, "the connection kept alive went on being answered")
            assertEquals(1L, proxy.keptAliveSerial, "the connection kept alive keeps its certificate")
            val health = JSONObjectUtils.parse(proxy.get(HEALTH_PATH))
            val details = JSONObjectUtils.getJSONObject(health, "details")
            val certificate = JSONObjectUtils.getJSONObject(details, "certificate")
            assertEquals("UP", certificate["status"], "no renewal was read as a failure")
        }

    /**
     * A container whose root and issuer are its address in `https`, which TLS ending at the server requires.
     */
    private class HttpsIssuerContainer : SympauthyContainer(SympauthyImage.resolve()) {
        override fun getIssuerUrl(): String = baseUrl.replaceFirst("http://", "https://")
    }

    /**
     * An authority issuing certificates for `localhost`, as an issuer of cert-manager's does, each to a key of its
     * own.
     */
    private class Authority {
        private val keyPair = rsaKeyPair()
        private val name = X500Name("CN=SympAuthy test authority")
        val certificate: X509Certificate = sign(
            subject = name,
            publicKey = keyPair,
            serial = 0,
            extensions = Extensions(Extension(Extension.basicConstraints, true, BasicConstraints(true).encoded))
        )

        /**
         * A new key, and a certificate for it of serial number [serial].
         */
        fun issue(serial: Long): Issued {
            val leafKey = rsaKeyPair()
            val names = GeneralNames(
                arrayOf(GeneralName(GeneralName.dNSName, "localhost"), GeneralName(GeneralName.iPAddress, "127.0.0.1"))
            )
            val leaf = sign(
                subject = X500Name("CN=localhost"),
                publicKey = leafKey,
                serial = serial,
                extensions = Extensions(Extension(Extension.subjectAlternativeName, false, names.encoded))
            )
            return Issued(leaf, leafKey.private, certificate)
        }

        private fun sign(subject: X500Name, publicKey: KeyPair, serial: Long, extensions: Extensions): X509Certificate {
            val algorithm = AlgorithmIdentifier(PKCSObjectIdentifiers.sha256WithRSAEncryption)
            val now = Instant.now()
            val tbs = V3TBSCertificateGenerator().apply {
                setSerialNumber(ASN1Integer(BigInteger.valueOf(serial)))
                setIssuer(name)
                setSubject(subject)
                setStartDate(Time(Date.from(now.minusSeconds(60))))
                setEndDate(Time(Date.from(now.plus(Duration.ofDays(1)))))
                setSubjectPublicKeyInfo(SubjectPublicKeyInfo.getInstance(publicKey.public.encoded))
                setSignature(algorithm)
                setExtensions(extensions)
            }.generateTBSCertificate()
            val signature = Signature.getInstance("SHA256withRSA").run {
                initSign(keyPair.private)
                update(tbs.encoded)
                sign()
            }
            val encoded = Certificate.getInstance(
                DERSequence(arrayOf<ASN1Encodable>(tbs, algorithm, DERBitString(signature)))
            ).encoded
            return CertificateFactory.getInstance("X.509").generateCertificate(encoded.inputStream()) as X509Certificate
        }
    }

    /**
     * What cert-manager writes into the Secret: `tls.crt`, `tls.key` and `ca.crt`.
     */
    private class Issued(val certificate: X509Certificate, val key: PrivateKey, val authority: X509Certificate)

    /**
     * The volume a Secret is mounted from, written as the kubelet writes it: each file a link through `..data` to the
     * timestamped directory holding the version written last.
     *
     * The kubelet's steps are taken by a container of their own, holding the volume the server mounts read-only, so
     * that the server reads a Linux file system swapped as on a node, whatever system the test runs on.
     */
    private class SecretVolume : AutoCloseable {
        private val kubelet: GenericContainer<*> = GenericContainer(DockerImageName.parse(KUBELET_IMAGE))
            .withCommand("sleep", "infinity")
            .withCreateContainerCmdModifier { command -> command.withVolumes(Volume(MOUNT_PATH)) }
            .apply { start() }
        private var version: String? = null
        private var versions = 0

        val containerId: String get() = kubelet.containerId

        /**
         * Replace what the Secret holds with [issued], as the kubelet does: a new timestamped directory written,
         * `..data` swapped onto it in one rename, then the one it replaced deleted.
         */
        fun write(issued: Issued) {
            val timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy_MM_dd_HH_mm_ss"))
            val next = "..$timestamp.${++versions}"
            mapOf(
                "tls.crt" to pem(PemObject("CERTIFICATE", issued.certificate.encoded)),
                "tls.key" to pem(PemObject("PRIVATE KEY", issued.key.encoded)),
                "ca.crt" to pem(PemObject("CERTIFICATE", issued.authority.encoded)),
            ).forEach { (file, content) ->
                kubelet.copyFileToContainer(Transferable.of(content, FILE_MODE), "$MOUNT_PATH/$next/$file")
            }
            val swap = listOfNotNull(
                "cd $MOUNT_PATH",
                "chmod 755 $next",
                "ln -s $next ..data_tmp",
                "mv -T ..data_tmp ..data",
                "for file in tls.crt tls.key ca.crt; do [ -L \$file ] || ln -s ..data/\$file \$file; done",
                version?.let { "rm -rf $it" },
            ).joinToString(" && ")
            val result = kubelet.execInContainer("sh", "-c", swap)
            check(result.exitCode == 0) { "the swap failed: ${result.stderr}" }
            version = next
        }

        override fun close() = kubelet.close()

        private companion object {
            /**
             * `-rw-r--r--`, the mode a Secret's files are mounted with unless a deployment sets another, which the
             * user the image runs as reads.
             */
            const val FILE_MODE = 0b110_100_100
        }
    }

    /**
     * A reverse proxy re-encrypting to the server: it trusts [authority] alone and checks that the certificate names
     * [host]. Until it is closed, it sends a request every [PROXY_INTERVAL] over one connection kept alive, and over
     * a new one.
     */
    private class Proxy(authority: Authority, private val host: String, private val port: Int) : AutoCloseable {

        private val context: SSLContext = SSLContext.getInstance("TLS").apply {
            val trusted = KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                setCertificateEntry("authority", authority.certificate)
            }
            val trustManagers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
                .apply { init(trusted) }
                .trustManagers
            init(null, trustManagers, null)
        }

        val failures: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val keptAliveAnswers = AtomicInteger()
        private val running = AtomicBoolean(true)
        private val keptAlive = open()
        val keptAliveSerial: Long = keptAlive.session.peerCertificates.serialOf()

        private val traffic = thread(name = "proxy") {
            while (running.get()) {
                try {
                    assertAnswered(exchange(keptAlive, READINESS_PATH, close = false))
                    keptAliveAnswers.incrementAndGet()
                } catch (e: Exception) {
                    failures.add("connection kept alive: $e")
                    running.set(false)
                }
                try {
                    get(READINESS_PATH)
                } catch (e: Exception) {
                    failures.add("new connection: $e")
                }
                Thread.sleep(PROXY_INTERVAL.toMillis())
            }
        }

        /**
         * The serial number of the certificate a new connection is presented.
         */
        fun openedSerial(): Long = open().use { it.session.peerCertificates.serialOf() }

        /**
         * The body [path] is answered with over a new connection, failing on any status but `200`.
         */
        fun get(path: String): String = open().use { socket ->
            exchange(socket, path, close = true).also(::assertAnswered).body
        }

        override fun close() {
            running.set(false)
            traffic.join()
            keptAlive.close()
        }

        private fun open(): SSLSocket = (context.socketFactory.createSocket(host, port) as SSLSocket).apply {
            sslParameters = sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            soTimeout = SOCKET_TIMEOUT.toMillis().toInt()
            startHandshake()
        }

        private fun assertAnswered(response: Response) {
            check(response.status == 200) { "answered ${response.status}: ${response.body}" }
        }

        private fun Array<java.security.cert.Certificate>.serialOf(): Long =
            (first() as X509Certificate).serialNumber.toLong()
    }

    private class Response(val status: Int, val body: String)

    private companion object {
        const val MOUNT_PATH = "/etc/sympauthy/tls"
        const val KUBELET_IMAGE = "alpine:3.21"
        const val READINESS_PATH = "/health/readiness"
        const val HEALTH_PATH = "/health"
        const val ROTATIONS = 3L
        val PROXY_INTERVAL: Duration = Duration.ofMillis(100)
        val SOCKET_TIMEOUT: Duration = Duration.ofSeconds(10)

        /**
         * The files read again every second, the shortest interval, so a renewal is served as soon as it can be.
         */
        val TLS: Map<String, Any> = mapOf(
            "server" to mapOf(
                "ssl" to mapOf(
                    "termination" to "server",
                    "certificate-path" to "$MOUNT_PATH/tls.crt",
                    "key-path" to "$MOUNT_PATH/tls.key",
                    "refresh-interval" to "1s",
                )
            )
        )

        fun rsaKeyPair(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

        fun pem(block: PemObject): String = StringWriter().also { writer ->
            PemWriter(writer).use { it.writeObject(block) }
        }.toString()

        /**
         * One HTTP/1.1 request for [path] over [socket], and its response, read to the end of its body so that the
         * connection can carry the next. [close] asks the server to close the connection after it.
         */
        fun exchange(socket: SSLSocket, path: String, close: Boolean): Response {
            val connection = if (close) "close" else "keep-alive"
            socket.outputStream.apply {
                write("GET $path HTTP/1.1\r\nHost: localhost\r\nConnection: $connection\r\n\r\n".toByteArray())
                flush()
            }
            // Unbuffered, so that nothing past this response is read off the connection the next request uses.
            val input = socket.inputStream
            val status = readLine(input).split(" ")[1].toInt()
            val headers = generateSequence { readLine(input).takeIf { it.isNotEmpty() } }
                .associate { line -> line.substringBefore(":").lowercase() to line.substringAfter(":").trim() }
            val body = if (headers["transfer-encoding"] == "chunked") {
                readChunked(input)
            } else {
                input.readNBytes(headers["content-length"]?.toInt() ?: 0)
            }
            return Response(status, String(body))
        }

        private fun readChunked(input: InputStream): ByteArray {
            val body = ByteArrayOutputStream()
            while (true) {
                val size = readLine(input).substringBefore(";").trim().toInt(16)
                if (size == 0) {
                    readLine(input)
                    return body.toByteArray()
                }
                body.write(input.readNBytes(size))
                readLine(input)
            }
        }

        private fun readLine(input: InputStream): String {
            val line = ByteArrayOutputStream()
            while (true) {
                val byte = input.read()
                check(byte != -1) { "the connection closed" }
                if (byte == '\n'.code) return line.toString(Charsets.US_ASCII).trimEnd('\r')
                line.write(byte)
            }
        }
    }
}
