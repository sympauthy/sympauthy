package com.sympauthy.config.ssl

import com.sympauthy.config.ConfigParser
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.config.ssl.SslConfigurationProperties.Companion.CERTIFICATE_PATH_KEY
import com.sympauthy.config.ssl.SslConfigurationProperties.Companion.KEY_PATH_KEY
import com.sympauthy.config.ssl.SslConfigurationProperties.Companion.REFRESH_INTERVAL_KEY
import com.sympauthy.config.ssl.SslConfigurationProperties.Companion.TERMINATION_KEY
import com.sympauthy.platform.ssl.PemPrivateKey
import com.sympauthy.platform.ssl.decodePemCertificates
import com.sympauthy.platform.ssl.decodePemPrivateKeysOrNull
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.security.cert.X509Certificate
import java.time.Duration

data class ParsedSslConfig(
    /**
     * Where TLS ends, [TlsTermination.SERVER] where `server.ssl.termination` was refused.
     */
    val termination: TlsTermination,
    val certificatePath: String?,
    val keyPath: String?,
    val refreshInterval: Duration?,
    val files: ParsedSslFiles
)

/**
 * What the certificate file and the key file hold, each null where its file was refused or not named.
 */
data class ParsedSslFiles(
    val chain: List<X509Certificate>?,
    val keys: List<PemPrivateKey>?
)

/**
 * Reads the `server.ssl` section, and the certificate and key files it names.
 *
 * [readFile] reads a file's bytes, and is the JDK's unless a test hands another.
 */
@Singleton
class SslConfigParser internal constructor(
    private val parser: ConfigParser,
    private val readFile: (Path) -> ByteArray
) {

    @Inject
    constructor(parser: ConfigParser) : this(parser, Files::readAllBytes)

    /**
     * Read where TLS ends, and the certificate's keys and files where it ends at the server, which is where a
     * refused `server.ssl.termination` is read as ending. Elsewhere, the certificate's keys are not read: they are
     * refused as written, by the validator.
     */
    fun parse(
        ctx: ConfigParsingContext,
        properties: SslConfigurationProperties
    ): ParsedSslConfig {
        val termination = ctx.parse {
            parser.getEnumOrThrow<SslConfigurationProperties, TlsTermination>(
                properties, TERMINATION_KEY, SslConfigurationProperties::termination
            )
        } ?: TlsTermination.SERVER
        if (termination != TlsTermination.SERVER) {
            return ParsedSslConfig(termination, null, null, null, ParsedSslFiles(null, null))
        }
        val certificatePath = ctx.parse {
            parser.getStringOrThrow(properties, CERTIFICATE_PATH_KEY, SslConfigurationProperties::certificatePath)
        }
        val keyPath = ctx.parse {
            parser.getStringOrThrow(properties, KEY_PATH_KEY, SslConfigurationProperties::keyPath)
        }
        val refreshInterval = ctx.parse {
            parser.getDurationOrThrow(properties, REFRESH_INTERVAL_KEY, SslConfigurationProperties::refreshInterval)
        }
        val files = parseFiles(ctx, certificatePath, keyPath)
        return ParsedSslConfig(termination, certificatePath, keyPath, refreshInterval, files)
    }

    /**
     * What the files at [certificatePath] and [keyPath] hold, each refused into [ctx] against its key where it is
     * missing, cannot be read or holds no PEM of what its key names. A path that is null is not read.
     *
     * The two files are read as one pair: the certificate is read again after the key, and both are read again
     * where it changed in between, up to [MAX_PAIR_READS] times. A Kubernetes Secret is replaced by swapping the
     * directory both files are reached through, so a swap landing between the two reads would otherwise pair the
     * certificate it replaced with the key replacing it.
     */
    fun parseFiles(
        ctx: ConfigParsingContext,
        certificatePath: String?,
        keyPath: String?
    ): ParsedSslFiles {
        var attempt = ctx.child()
        var files = readPair(attempt, certificatePath, keyPath)
        var reads = 1
        while (files.certificateChanged && reads < MAX_PAIR_READS) {
            attempt = ctx.child()
            files = readPair(attempt, certificatePath, keyPath)
            reads++
        }
        ctx.merge(attempt)
        return ParsedSslFiles(
            chain = files.certificate?.let { (path, content) -> ctx.parse { parseCertificateChain(path, content) } },
            keys = files.key?.let { (path, content) -> ctx.parse { parsePrivateKeys(path, content) } }
        )
    }

    /**
     * The content of each file, the certificate read before and after the key.
     */
    private fun readPair(ctx: ConfigParsingContext, certificatePath: String?, keyPath: String?): PairRead {
        val certificate = certificatePath?.let { path -> ctx.parse { read(CERTIFICATE_PATH_KEY, path) } }
        val key = keyPath?.let { path -> ctx.parse { read(KEY_PATH_KEY, path) } }
        // Only a pair both of whose files were read can have been read across a swap.
        val certificateChanged = certificatePath != null && certificate != null && key != null &&
            ctx.child().parse { read(CERTIFICATE_PATH_KEY, certificatePath) }?.contentEquals(certificate) != true
        return PairRead(
            certificate = certificate?.let { certificatePath to it },
            key = key?.let { keyPath to it },
            certificateChanged = certificateChanged
        )
    }

    private class PairRead(
        val certificate: Pair<String, ByteArray>?,
        val key: Pair<String, ByteArray>?,
        val certificateChanged: Boolean
    )

    private fun parseCertificateChain(path: String, content: ByteArray): List<X509Certificate> {
        val chain = decodePemCertificates(content)
        if (chain.isEmpty()) {
            throw configExceptionOf(CERTIFICATE_PATH_KEY, "config.server.ssl.invalid_certificate", "path" to path)
        }
        return chain
    }

    private fun parsePrivateKeys(path: String, content: ByteArray): List<PemPrivateKey> =
        decodePemPrivateKeysOrNull(content)
            ?: throw configExceptionOf(KEY_PATH_KEY, "config.server.ssl.invalid_key", "path" to path)

    /**
     * The content of the file at [path], refused against [key].
     *
     * Only a regular file is opened, through whatever symbolic links lead to it, since that is how a Kubernetes
     * Secret is mounted.
     */
    private fun read(key: String, path: String): ByteArray {
        val file = try {
            Path.of(path)
        } catch (_: InvalidPathException) {
            throw configExceptionOf(key, "config.server.ssl.not_found", "path" to path)
        }
        // notExists rather than !exists: a path whose existence cannot be told, under a directory this user cannot
        // enter, is one that cannot be read rather than one that is missing.
        if (Files.notExists(file)) {
            throw configExceptionOf(key, "config.server.ssl.not_found", "path" to path)
        }
        if (!Files.isRegularFile(file)) {
            throw configExceptionOf(key, "config.server.ssl.unreadable", "path" to path)
        }
        return try {
            readFile(file)
        } catch (_: IOException) {
            throw configExceptionOf(key, "config.server.ssl.unreadable", "path" to path)
        }
    }

    private companion object {

        /**
         * How many times the pair is read before what was read last is checked as it is. A Secret is not
         * replaced twice within a reload, so a pair still changing after that is not one the kubelet is swapping.
         */
        const val MAX_PAIR_READS = 3
    }
}
