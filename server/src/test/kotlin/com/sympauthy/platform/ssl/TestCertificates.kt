package com.sympauthy.platform.ssl

import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.DERBitString
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.Certificate
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.asn1.x509.Time
import org.bouncycastle.asn1.x509.V3TBSCertificateGenerator
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.util.io.pem.PemHeader
import org.bouncycastle.util.io.pem.PemObject
import org.bouncycastle.util.io.pem.PemWriter
import java.io.StringWriter
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.ECPrivateKey
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.util.Date
import org.bouncycastle.asn1.sec.ECPrivateKey as Sec1EcPrivateKey

/**
 * Keys, certificates and their PEM encodings, generated for a test rather than read from a file checked in.
 */
object TestCertificates {

    fun rsaKeyPair(bits: Int = 2048): KeyPair =
        KeyPairGenerator.getInstance("RSA").apply { initialize(bits) }.generateKeyPair()

    /**
     * A key pair on [curve], spelled as the JDK names it — `secp256r1` — or, for a curve the JDK no longer
     * generates such as `secp256k1`, as Bouncy Castle does.
     */
    fun ecKeyPair(curve: String = "secp256r1"): KeyPair {
        val generator = if (curve == "secp256k1") {
            KeyPairGenerator.getInstance("EC", BouncyCastleProvider())
        } else {
            KeyPairGenerator.getInstance("EC")
        }
        return generator.apply { initialize(ECGenParameterSpec(curve)) }.generateKeyPair()
    }

    fun ed25519KeyPair(): KeyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()

    /**
     * A certificate for [keyPair]'s public key, of serial number [serial], naming [subject] and [issuer], signed by
     * [keyPair] itself.
     */
    fun certificateOf(
        keyPair: KeyPair,
        serial: Long = 1,
        subject: String = "CN=localhost",
        issuer: String = subject
    ): X509Certificate {
        val isRsa = keyPair.private.algorithm == "RSA"
        val signatureAlgorithm = AlgorithmIdentifier(
            if (isRsa) PKCSObjectIdentifiers.sha256WithRSAEncryption else X9ObjectIdentifiers.ecdsa_with_SHA256
        )
        val now = Instant.now()
        val tbs = V3TBSCertificateGenerator().apply {
            setSerialNumber(ASN1Integer(BigInteger.valueOf(serial)))
            setIssuer(X500Name(issuer))
            setSubject(X500Name(subject))
            setStartDate(Time(Date.from(now.minusSeconds(60))))
            setEndDate(Time(Date.from(now.plusSeconds(3600))))
            setSubjectPublicKeyInfo(SubjectPublicKeyInfo.getInstance(keyPair.public.encoded))
            setSignature(signatureAlgorithm)
        }.generateTBSCertificate()
        val signature = Signature.getInstance(if (isRsa) "SHA256withRSA" else "SHA256withECDSA").run {
            initSign(keyPair.private)
            update(tbs.encoded)
            sign()
        }
        val encoded = Certificate.getInstance(DERSequence(arrayOf(tbs, signatureAlgorithm, DERBitString(signature))))
            .encoded
        return CertificateFactory.getInstance("X.509").generateCertificate(encoded.inputStream()) as X509Certificate
    }

    fun certificatePem(vararg certificates: X509Certificate): String =
        pem(*certificates.map { PemObject("CERTIFICATE", it.encoded) }.toTypedArray())

    fun pkcs8Pem(key: PrivateKey): String = pem(PemObject("PRIVATE KEY", key.encoded))

    /**
     * [key] in the encoding `openssl` calls traditional: PKCS#1 for an RSA key, and SEC 1 for an ECDSA key, naming
     * its curve as `openssl` does.
     */
    fun traditionalPem(key: PrivateKey, encrypted: Boolean = false): String {
        val info = PrivateKeyInfo.getInstance(key.encoded)
        val (type, content) = if (key is ECPrivateKey) {
            val inner = Sec1EcPrivateKey.getInstance(info.parsePrivateKey())
            "EC PRIVATE KEY" to Sec1EcPrivateKey(
                key.params.order.bitLength(), inner.key, info.privateKeyAlgorithm.parameters
            ).encoded
        } else {
            "RSA PRIVATE KEY" to info.parsePrivateKey().toASN1Primitive().encoded
        }
        val headers = if (encrypted) {
            listOf(PemHeader("Proc-Type", "4,ENCRYPTED"), PemHeader("DEK-Info", "AES-256-CBC,00"))
        } else {
            emptyList()
        }
        return pem(PemObject(type, headers, content))
    }

    fun pem(vararg blocks: PemObject): String = StringWriter().also { writer ->
        PemWriter(writer).use { pemWriter -> blocks.forEach(pemWriter::writeObject) }
    }.toString()
}
