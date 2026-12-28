package com.sympauthy.config.ssl

import com.sympauthy.config.Config
import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.platform.ssl.CertificatePair
import java.net.URI
import java.time.Duration

/**
 * Where TLS ends, whether the server answers HTTPS on its port because of it, and the certificate it answers with.
 *
 * Unlike every other domain, the disabled variant carries values of its own: where TLS ends is known whatever
 * else the configuration was refused for, and the server answers HTTPS with the configured certificate wherever both
 * files passed their checks. `docs/design/ssl.md` says why.
 */
sealed class SslConfig(
    configurationErrors: List<ConfigurationException>? = null
) : Config(configurationErrors) {

    /**
     * Where TLS ends, [TlsTermination.SERVER] while `server.ssl.termination` is itself refused.
     */
    abstract val termination: TlsTermination

    /**
     * The pair read at startup, or null where HTTPS is off or either file was refused.
     */
    abstract val certificatePair: CertificatePair?

    /**
     * Whether the server answers HTTPS, and only HTTPS, on its port.
     */
    val isHttps: Boolean get() = termination == TlsTermination.SERVER
}

/**
 * Where TLS ends, as `server.ssl.termination` names it.
 */
enum class TlsTermination {
    /**
     * The server answers HTTPS itself.
     */
    SERVER,

    /**
     * A proxy ends TLS and forwards plain HTTP to the server.
     */
    PROXY,

    /**
     * Nobody reaches the server over TLS, as on a developer's machine or in a test.
     */
    NONE;

    /**
     * Whether a protocol URL, [uri], is refused: one that is not `https`, unless TLS ends nowhere.
     */
    fun refuses(uri: URI): Boolean = this != NONE && uri.scheme != HTTPS

    private companion object {
        const val HTTPS = "https"
    }
}

/**
 * A configuration with HTTPS off where [https] is null, which it is unless TLS ends at the server.
 */
data class EnabledSslConfig(
    override val termination: TlsTermination,
    val https: HttpsConfig?
) : SslConfig() {
    override val certificatePair: CertificatePair? get() = https?.certificatePair
}

data class HttpsConfig(
    val certificatePath: String,
    val keyPath: String,
    val refreshInterval: Duration,
    val certificatePair: CertificatePair
)

class DisabledSslConfig(
    configurationErrors: List<ConfigurationException>,
    override val termination: TlsTermination,
    override val certificatePair: CertificatePair?
) : SslConfig(configurationErrors)
