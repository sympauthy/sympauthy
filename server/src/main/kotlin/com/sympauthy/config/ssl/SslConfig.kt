package com.sympauthy.config.ssl

import com.sympauthy.config.Config
import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.platform.ssl.CertificatePair
import java.time.Duration

/**
 * Whether the server answers HTTPS on its port, and the certificate it answers with.
 *
 * Unlike every other domain, the disabled variant carries values of its own: the server answers HTTPS whenever a
 * path key is written, with the configured certificate wherever both files passed their checks, whatever else the
 * configuration was refused for. `docs/design/ssl.md` says why.
 */
sealed class SslConfig(
    configurationErrors: List<ConfigurationException>? = null
) : Config(configurationErrors) {

    /**
     * Whether either path key is written, which turns HTTPS on and plain HTTP off.
     */
    abstract val isHttps: Boolean

    /**
     * The pair read at startup, or null where HTTPS is off or either file was refused.
     */
    abstract val certificatePair: CertificatePair?
}

/**
 * A configuration with HTTPS off where [https] is null.
 */
data class EnabledSslConfig(
    val https: HttpsConfig?
) : SslConfig() {
    override val isHttps: Boolean get() = https != null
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
    override val isHttps: Boolean,
    override val certificatePair: CertificatePair?
) : SslConfig(configurationErrors)
