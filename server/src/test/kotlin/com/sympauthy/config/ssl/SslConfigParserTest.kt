package com.sympauthy.config.ssl

import com.sympauthy.config.ConfigParser
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.platform.ssl.TestCertificates.certificateOf
import com.sympauthy.platform.ssl.TestCertificates.certificatePem
import com.sympauthy.platform.ssl.TestCertificates.pkcs8Pem
import com.sympauthy.platform.ssl.TestCertificates.rsaKeyPair
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.cert.X509Certificate

class SslConfigParserTest {

    @TempDir
    lateinit var directory: Path

    private val certificatePath get() = directory.resolve("tls.crt").toString()
    private val keyPath get() = directory.resolve("tls.key").toString()

    /**
     * A directory laid out as the kubelet mounts a Secret: each file a link through `..data` to the timestamped
     * directory holding the version [version] wrote, a new key and its certificate of serial number [version].
     */
    private fun writeVersion(version: Long): X509Certificate {
        val keyPair = rsaKeyPair()
        val certificate = certificateOf(keyPair, version)
        val versionDirectory = Files.createDirectory(directory.resolve("..$version"))
        Files.writeString(versionDirectory.resolve("tls.crt"), certificatePem(certificate))
        Files.writeString(versionDirectory.resolve("tls.key"), pkcs8Pem(keyPair.private))
        return certificate
    }

    /**
     * Point `..data` at the directory of [version], replacing the link in one rename, as the kubelet does.
     */
    private fun swapTo(version: Long) {
        val link = Files.createSymbolicLink(directory.resolve("..data_tmp"), Path.of("..$version"))
        Files.move(link, directory.resolve("..data"), ATOMIC_MOVE)
    }

    private fun mount(version: Long): X509Certificate {
        val certificate = writeVersion(version)
        swapTo(version)
        Files.createSymbolicLink(directory.resolve("tls.crt"), Path.of("..data/tls.crt"))
        Files.createSymbolicLink(directory.resolve("tls.key"), Path.of("..data/tls.key"))
        return certificate
    }

    @Test
    fun `parseFiles - Read the files of a Secret mounted through its data link`() {
        val certificate = mount(1)
        val reads = mutableListOf<Path>()
        val parser = SslConfigParser(ConfigParser()) { path -> reads.add(path); Files.readAllBytes(path) }
        val ctx = ConfigParsingContext()

        val files = parser.parseFiles(ctx, certificatePath, keyPath)

        assertFalse(ctx.hasErrors)
        assertEquals(listOf(certificate), files.chain)
        assertEquals(3, reads.size, "the certificate, the key, and the certificate again")
    }

    @Test
    fun `parseFiles - Read the pair again where the Secret was swapped between the certificate and the key`() {
        mount(1)
        val renewed = writeVersion(2)
        var swapped = false
        val parser = SslConfigParser(ConfigParser()) { path ->
            Files.readAllBytes(path).also {
                if (!swapped && path.toString() == certificatePath) {
                    swapTo(2)
                    swapped = true
                }
            }
        }
        val ctx = ConfigParsingContext()

        val files = parser.parseFiles(ctx, certificatePath, keyPath)
        val pair = SslConfigValidator().validateFiles(ctx, certificatePath, keyPath, files)

        assertFalse(ctx.hasErrors, ctx.errors.toString())
        assertEquals(renewed, pair!!.certificate)
    }
}
