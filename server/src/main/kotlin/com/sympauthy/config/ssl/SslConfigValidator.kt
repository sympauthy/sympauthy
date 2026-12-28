package com.sympauthy.config.ssl

import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.ConfigurationKeySegment.Companion.hyphenated
import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.config.ssl.SslConfigurationProperties.Companion.KEY_PATH_KEY
import com.sympauthy.config.ssl.SslConfigurationProperties.Companion.REFRESH_INTERVAL_KEY
import com.sympauthy.config.validatePositiveDuration
import com.sympauthy.platform.ssl.CertificatePair
import com.sympauthy.platform.ssl.PemPrivateKey
import com.sympauthy.platform.ssl.isKeyOf
import jakarta.inject.Singleton
import java.security.PrivateKey

@Singleton
class SslConfigValidator {

    /**
     * Check [parsed], and return the pair its files hold where both passed every check, whatever else was refused.
     *
     * [deploymentSslKeys] are the keys the deployment wrote under `server.ssl` in its own files: the refresh
     * interval the `default` environment ships is accepted while HTTPS is off.
     */
    fun validate(
        ctx: ConfigParsingContext,
        parsed: ParsedSslConfig,
        deploymentSslKeys: Set<String>
    ): CertificatePair? {
        validatePositiveDuration(ctx, REFRESH_INTERVAL_KEY, parsed.refreshInterval)
        if (!parsed.isHttps) {
            deploymentSslKeys.filter { hyphenated(it) == REFRESH_INTERVAL_KEY }.forEach { key ->
                ctx.addError(configExceptionOf(key, "config.server.ssl.refresh_interval.unnecessary"))
            }
            return null
        }
        return validateFiles(ctx, parsed.keyPath, parsed.files)
    }

    /**
     * The pair [files] holds, or null where either was refused while being read, or is refused here into [ctx]:
     * a key file holding other than one unencrypted private key the server serves TLS with, or a key that is not
     * the certificate's. [keyPath] is the path the key was read from, named in the error.
     *
     * A reload checks the files it read again with this, so it refuses what the startup refuses.
     */
    fun validateFiles(ctx: ConfigParsingContext, keyPath: String?, files: ParsedSslFiles): CertificatePair? {
        val keys = files.keys ?: return null
        val key = keys.singleOrNull()?.servableKeyOrNull()
        if (key == null) {
            ctx.addError(configExceptionOf(KEY_PATH_KEY, "config.server.ssl.invalid_key", "path" to keyPath.orEmpty()))
            return null
        }
        val chain = files.chain ?: return null
        if (!key.isKeyOf(chain.first())) {
            ctx.addError(configExceptionOf(KEY_PATH_KEY, "config.server.ssl.key_mismatch", "path" to keyPath.orEmpty()))
            return null
        }
        return CertificatePair(chain, key)
    }

    /**
     * The key, where it is one a browser negotiates TLS with and that is not weaker than what can be served: RSA
     * of [MIN_RSA_BITS] or more, or ECDSA on a named curve.
     */
    private fun PemPrivateKey.servableKeyOrNull(): PrivateKey? = when (this) {
        is PemPrivateKey.Rsa -> key.takeIf { bits >= MIN_RSA_BITS }
        is PemPrivateKey.Ec -> key
        PemPrivateKey.Encrypted, PemPrivateKey.Unsupported -> null
    }

    private companion object {
        const val MIN_RSA_BITS = 2048
    }
}
