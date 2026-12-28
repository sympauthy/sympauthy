package com.sympauthy.config.ssl

import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.ConfigurationKeySegment.Companion.hyphenated
import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.config.ssl.SslConfigurationProperties.Companion.CERTIFICATE_PATH_KEY
import com.sympauthy.config.ssl.SslConfigurationProperties.Companion.KEY_PATH_KEY
import com.sympauthy.config.ssl.SslConfigurationProperties.Companion.REFRESH_INTERVAL_KEY
import com.sympauthy.config.validatePositiveDuration
import com.sympauthy.platform.ssl.CertificatePair
import com.sympauthy.platform.ssl.PemPrivateKey
import com.sympauthy.platform.ssl.isKeyOf
import jakarta.inject.Singleton
import java.security.KeyStoreException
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
        return validateFiles(ctx, parsed.certificatePath, parsed.keyPath, parsed.files)
    }

    /**
     * The pair [files] holds, or null where either was refused while being read, or is refused here into [ctx]:
     * a key file holding other than one unencrypted private key the server serves TLS with, a key that is not the
     * certificate's, or a chain the TLS engine cannot hold — one where a certificate is not followed by the one
     * that issued it, or holds one twice. [certificatePath] and [keyPath] are the paths the files were read from,
     * named in the errors.
     */
    fun validateFiles(
        ctx: ConfigParsingContext,
        certificatePath: String?,
        keyPath: String?,
        files: ParsedSslFiles
    ): CertificatePair? {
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
        val pair = CertificatePair(chain, key)
        try {
            pair.toKeyStore()
        } catch (_: KeyStoreException) {
            ctx.addError(
                configExceptionOf(
                    CERTIFICATE_PATH_KEY, "config.server.ssl.invalid_certificate", "path" to certificatePath.orEmpty()
                )
            )
            return null
        }
        return pair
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
