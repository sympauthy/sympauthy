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
     * [deploymentSslKeys] are the keys the deployment wrote under `server.ssl` in its own files. Where TLS does not
     * end at the server, each of the certificate's keys among them is refused as unnecessary, and with nothing
     * else: the files are not read, and the refresh interval the `default` environment ships is accepted.
     */
    fun validate(
        ctx: ConfigParsingContext,
        parsed: ParsedSslConfig,
        deploymentSslKeys: Set<String>
    ): CertificatePair? {
        if ((parsed.termination ?: TlsTermination.SERVER) != TlsTermination.SERVER) {
            deploymentSslKeys.forEach { key ->
                UNNECESSARY_UNLESS_AT_SERVER[hyphenated(key)]?.let { messageId ->
                    ctx.addError(configExceptionOf(key, messageId))
                }
            }
            return null
        }
        validatePositiveDuration(ctx, REFRESH_INTERVAL_KEY, parsed.refreshInterval)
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

        /**
         * The certificate's keys, each with the code it is refused under where TLS does not end at the server.
         */
        val UNNECESSARY_UNLESS_AT_SERVER = mapOf(
            CERTIFICATE_PATH_KEY to "config.server.ssl.certificate_path.unnecessary",
            KEY_PATH_KEY to "config.server.ssl.key_path.unnecessary",
            REFRESH_INTERVAL_KEY to "config.server.ssl.refresh_interval.unnecessary"
        )
    }
}
