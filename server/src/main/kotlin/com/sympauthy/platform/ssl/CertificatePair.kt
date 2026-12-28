package com.sympauthy.platform.ssl

import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.DERBitString
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.Certificate
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.asn1.x509.Time
import org.bouncycastle.asn1.x509.V3TBSCertificateGenerator
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers
import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAKey
import java.security.spec.ECGenParameterSpec
import java.time.Duration
import java.time.Instant
import java.util.Date

/**
 * A certificate, followed by the intermediate certificates of its chain, and the private key of the first.
 */
class CertificatePair(
    val chain: List<X509Certificate>,
    val key: PrivateKey
) {

    /**
     * The certificate the server presents, the first of its chain.
     */
    val certificate: X509Certificate get() = chain.first()

    /**
     * The pair as a key store holding one entry, under [KEY_ALIAS] and protected by [KEY_STORE_PASSWORD], which is
     * what the TLS engine reads a key from.
     */
    fun toKeyStore(): KeyStore = KeyStore.getInstance("PKCS12").apply {
        load(null, null)
        setKeyEntry(KEY_ALIAS, key, KEY_STORE_PASSWORD.toCharArray(), chain.toTypedArray())
    }

    /**
     * Whether this pair holds the same certificates and the same key as [other].
     */
    fun isSameAs(other: CertificatePair): Boolean =
        chain.size == other.chain.size &&
            chain.zip(other.chain).all { (mine, theirs) -> mine.encoded.contentEquals(theirs.encoded) } &&
            key.encoded.contentEquals(other.key.encoded)

    companion object {

        /**
         * The alias of the one entry of [toKeyStore].
         */
        const val KEY_ALIAS = "server"

        /**
         * The password of the key store [toKeyStore] builds. It protects nothing: the store lives in memory, and the
         * key it holds was read from a file in the clear.
         */
        const val KEY_STORE_PASSWORD = "sympauthy"

        /**
         * How long the certificate [selfSigned] generates is valid for. It is served only until a restart with
         * valid files, and nothing that reaches the server while it is served checks it.
         */
        private val SELF_SIGNED_VALIDITY: Duration = Duration.ofDays(365)

        /**
         * A pair of a certificate signed by its own key, an ECDSA key on P-256 generated for it, which the server
         * presents while it cannot serve the one configured.
         */
        fun selfSigned(now: Instant = Instant.now()): CertificatePair {
            val keyPair = KeyPairGenerator.getInstance("EC")
                .apply { initialize(ECGenParameterSpec("secp256r1")) }
                .generateKeyPair()
            val name = X500Name("CN=SympAuthy self-signed")
            val signatureAlgorithm = AlgorithmIdentifier(X9ObjectIdentifiers.ecdsa_with_SHA256)
            val tbs = V3TBSCertificateGenerator().apply {
                setSerialNumber(ASN1Integer(BigInteger(Long.SIZE_BITS, SecureRandom())))
                setIssuer(name)
                setSubject(name)
                setStartDate(Time(Date.from(now)))
                setEndDate(Time(Date.from(now.plus(SELF_SIGNED_VALIDITY))))
                setSubjectPublicKeyInfo(SubjectPublicKeyInfo.getInstance(keyPair.public.encoded))
                setSignature(signatureAlgorithm)
            }.generateTBSCertificate()
            val signature = Signature.getInstance("SHA256withECDSA").run {
                initSign(keyPair.private)
                update(tbs.encoded)
                sign()
            }
            val encoded = Certificate.getInstance(
                DERSequence(arrayOf(tbs, signatureAlgorithm, DERBitString(signature)))
            ).encoded
            val certificate = CertificateFactory.getInstance("X.509")
                .generateCertificate(encoded.inputStream()) as X509Certificate
            return CertificatePair(listOf(certificate), keyPair.private)
        }
    }
}

/**
 * Whether this key is the private key of [certificate]: whether what it signs, [certificate]'s public key verifies.
 */
fun PrivateKey.isKeyOf(certificate: X509Certificate): Boolean {
    val signatureAlgorithm = when {
        this is RSAKey && certificate.publicKey is RSAKey -> "SHA256withRSA"
        algorithm == "EC" && certificate.publicKey.algorithm == "EC" -> "SHA256withECDSA"
        else -> return false
    }
    return try {
        val signed = Signature.getInstance(signatureAlgorithm).run {
            initSign(this@isKeyOf)
            update(PAIRING_PROBE)
            sign()
        }
        Signature.getInstance(signatureAlgorithm).run {
            initVerify(certificate.publicKey)
            update(PAIRING_PROBE)
            verify(signed)
        }
    } catch (_: GeneralSecurityException) {
        false
    }
}

private val PAIRING_PROBE = "sympauthy".toByteArray()
