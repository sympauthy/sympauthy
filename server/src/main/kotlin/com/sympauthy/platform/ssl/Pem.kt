package com.sympauthy.platform.ssl

import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.sec.SECObjectIdentifiers
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers
import org.bouncycastle.util.io.pem.PemHeader
import org.bouncycastle.util.io.pem.PemObject
import org.bouncycastle.util.io.pem.PemReader
import java.io.ByteArrayInputStream
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.RSAPrivateCrtKey
import java.security.spec.PKCS8EncodedKeySpec
import org.bouncycastle.asn1.pkcs.RSAPrivateKey as Pkcs1RsaPrivateKey
import org.bouncycastle.asn1.sec.ECPrivateKey as Sec1EcPrivateKey

/**
 * The certificates [content] holds as PEM, in the order it holds them, or an empty list where it holds none or a
 * block that does not decode. A block of another type is ignored.
 */
fun decodePemCertificates(content: ByteArray): List<X509Certificate> {
    val blocks = readPemBlocksOrNull(content) ?: return emptyList()
    val factory = CertificateFactory.getInstance("X.509")
    return try {
        blocks.filter { it.type == CERTIFICATE }
            .map { factory.generateCertificate(ByteArrayInputStream(it.content)) as X509Certificate }
    } catch (_: CertificateException) {
        emptyList()
    }
}

/**
 * The private keys [content] holds as PEM, in every encoding cert-manager writes: PKCS#1 for RSA, SEC 1 for ECDSA,
 * and PKCS#8 for either. A block of another type, such as the `EC PARAMETERS` block `openssl ecparam` writes or a
 * certificate, is ignored. Null where [content] is not PEM that decodes.
 */
fun decodePemPrivateKeysOrNull(content: ByteArray): List<PemPrivateKey>? {
    val blocks = readPemBlocksOrNull(content) ?: return null
    return blocks.mapNotNull { block ->
        when (block.type) {
            PKCS8_KEY -> decodeKeyInfo { PrivateKeyInfo.getInstance(block.content) }
            PKCS8_ENCRYPTED_KEY -> PemPrivateKey.Encrypted
            PKCS1_RSA_KEY -> if (block.isEncrypted) PemPrivateKey.Encrypted else decodeKeyInfo {
                PrivateKeyInfo(
                    AlgorithmIdentifier(PKCSObjectIdentifiers.rsaEncryption, DERNull.INSTANCE),
                    Pkcs1RsaPrivateKey.getInstance(block.content)
                )
            }

            SEC1_EC_KEY -> if (block.isEncrypted) PemPrivateKey.Encrypted else decodeKeyInfo {
                val key = Sec1EcPrivateKey.getInstance(block.content)
                PrivateKeyInfo(AlgorithmIdentifier(X9ObjectIdentifiers.id_ecPublicKey, key.parametersObject), key)
            }

            else -> null
        }
    }
}

/**
 * What one private-key block of a PEM file holds, as far as serving TLS with it goes.
 */
sealed class PemPrivateKey {

    /**
     * A key encrypted under a password, which the server does not read.
     */
    data object Encrypted : PemPrivateKey()

    /**
     * A key of an algorithm, or on a curve, the server does not serve TLS with, or one that does not decode.
     */
    data object Unsupported : PemPrivateKey()

    data class Rsa(val key: RSAPrivateCrtKey) : PemPrivateKey() {
        val bits: Int get() = key.modulus.bitLength()
    }

    data class Ec(val key: ECPrivateKey, val curve: NamedCurve) : PemPrivateKey()
}

/**
 * The curves an ECDSA key may be on: the NIST curves TLS clients accept, and cert-manager issues keys on.
 */
enum class NamedCurve(internal val oid: ASN1ObjectIdentifier) {
    P_256(SECObjectIdentifiers.secp256r1),
    P_384(SECObjectIdentifiers.secp384r1),
    P_521(SECObjectIdentifiers.secp521r1);

    internal companion object {
        fun ofOrNull(oid: ASN1ObjectIdentifier): NamedCurve? = entries.firstOrNull { it.oid == oid }
    }
}

/**
 * The key [info] encodes, read through the JDK's own key factories so that it is the key the TLS engine signs with.
 * A curve given by its parameters rather than its name is unsupported: no TLS client negotiates one.
 */
private fun decodeKeyInfo(info: () -> PrivateKeyInfo): PemPrivateKey = try {
    val keyInfo = info()
    val spec = PKCS8EncodedKeySpec(keyInfo.encoded)
    val algorithm = keyInfo.privateKeyAlgorithm
    when (algorithm.algorithm) {
        // A key without its CRT parameters decodes to another type, and is not one a key file holds.
        PKCSObjectIdentifiers.rsaEncryption ->
            (KeyFactory.getInstance("RSA").generatePrivate(spec) as? RSAPrivateCrtKey)
                ?.let(PemPrivateKey::Rsa)
                ?: PemPrivateKey.Unsupported

        X9ObjectIdentifiers.id_ecPublicKey -> (algorithm.parameters as? ASN1ObjectIdentifier)
            ?.let(NamedCurve::ofOrNull)
            ?.let { PemPrivateKey.Ec(KeyFactory.getInstance("EC").generatePrivate(spec) as ECPrivateKey, it) }
            ?: PemPrivateKey.Unsupported

        else -> PemPrivateKey.Unsupported
    }
} catch (_: IllegalArgumentException) {
    PemPrivateKey.Unsupported
} catch (_: IOException) {
    PemPrivateKey.Unsupported
} catch (_: GeneralSecurityException) {
    PemPrivateKey.Unsupported
}

/**
 * Every PEM block of [content], or null where a block opens and does not decode. Text around the blocks is skipped,
 * as `openssl` skips it.
 */
private fun readPemBlocksOrNull(content: ByteArray): List<PemObject>? = try {
    PemReader(content.inputStream().reader(Charsets.US_ASCII)).use { reader ->
        generateSequence { reader.readPemObject() }.toList()
    }
} catch (_: IOException) {
    null
} catch (_: IllegalArgumentException) {
    null
}

/**
 * Whether the block is encrypted the way OpenSSL encrypts a PKCS#1 or SEC 1 key: under a `Proc-Type` header.
 */
private val PemObject.isEncrypted: Boolean
    get() = headers.filterIsInstance<PemHeader>().any { it.name == "Proc-Type" && it.value.contains("ENCRYPTED") }

private const val CERTIFICATE = "CERTIFICATE"
private const val PKCS8_KEY = "PRIVATE KEY"
private const val PKCS8_ENCRYPTED_KEY = "ENCRYPTED PRIVATE KEY"
private const val PKCS1_RSA_KEY = "RSA PRIVATE KEY"
private const val SEC1_EC_KEY = "EC PRIVATE KEY"
