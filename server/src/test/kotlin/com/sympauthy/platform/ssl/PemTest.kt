package com.sympauthy.platform.ssl

import com.sympauthy.platform.ssl.TestCertificates.certificateOf
import com.sympauthy.platform.ssl.TestCertificates.certificatePem
import com.sympauthy.platform.ssl.TestCertificates.ecKeyPair
import com.sympauthy.platform.ssl.TestCertificates.ed25519KeyPair
import com.sympauthy.platform.ssl.TestCertificates.pem
import com.sympauthy.platform.ssl.TestCertificates.pkcs8Pem
import com.sympauthy.platform.ssl.TestCertificates.rsaKeyPair
import com.sympauthy.platform.ssl.TestCertificates.traditionalPem
import org.bouncycastle.asn1.sec.SECObjectIdentifiers
import org.bouncycastle.util.io.pem.PemObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PemTest {

    @Test
    fun `decodePemCertificates - Decode a certificate followed by its chain, in order`() {
        val leaf = certificateOf(rsaKeyPair(), serial = 1)
        val intermediate = certificateOf(rsaKeyPair(), serial = 2)

        val certificates = decodePemCertificates(certificatePem(leaf, intermediate).toByteArray())

        assertEquals(listOf(leaf, intermediate), certificates)
    }

    @Test
    fun `decodePemCertificates - Decode none from a file holding only a key`() {
        assertEquals(emptyList<Any>(), decodePemCertificates(pkcs8Pem(rsaKeyPair().private).toByteArray()))
    }

    @Test
    fun `decodePemCertificates - Decode none from a certificate block that does not decode`() {
        val content = pem(PemObject("CERTIFICATE", byteArrayOf(1, 2, 3))).toByteArray()

        assertEquals(emptyList<Any>(), decodePemCertificates(content))
    }

    @Test
    fun `decodePemPrivateKeys - Decode an RSA key in PKCS#1 and in PKCS#8 alike`() {
        val key = rsaKeyPair().private

        assertEquals(listOf(PemPrivateKey.Rsa(key as java.security.interfaces.RSAPrivateCrtKey)),
            decodePemPrivateKeys(traditionalPem(key).toByteArray()))
        assertEquals(listOf(PemPrivateKey.Rsa(key)), decodePemPrivateKeys(pkcs8Pem(key).toByteArray()))
    }

    @Test
    fun `decodePemPrivateKeys - Decode an ECDSA key in SEC 1 and in PKCS#8 with its curve`() {
        listOf("secp256r1" to NamedCurve.P_256, "secp384r1" to NamedCurve.P_384, "secp521r1" to NamedCurve.P_521)
            .forEach { (curve, named) ->
                val key = ecKeyPair(curve).private
                listOf(traditionalPem(key), pkcs8Pem(key)).forEach { encoded ->
                    val decoded = assertInstanceOf(
                        PemPrivateKey.Ec::class.java, decodePemPrivateKeys(encoded.toByteArray())!!.single()
                    )
                    assertEquals(named, decoded.curve)
                    assertEquals((key as java.security.interfaces.ECPrivateKey).s, decoded.key.s)
                }
            }
    }

    @Test
    fun `decodePemPrivateKeys - Ignore the EC PARAMETERS block openssl ecparam writes beside the key`() {
        val key = ecKeyPair().private
        val parameters = pem(PemObject("EC PARAMETERS", SECObjectIdentifiers.secp256r1.encoded))

        val keys = decodePemPrivateKeys((parameters + traditionalPem(key)).toByteArray())

        assertEquals(1, keys!!.size)
        assertInstanceOf(PemPrivateKey.Ec::class.java, keys.single())
    }

    @Test
    fun `decodePemPrivateKeys - Ignore a certificate beside the key`() {
        val keyPair = rsaKeyPair()
        val content = certificatePem(certificateOf(keyPair)) + pkcs8Pem(keyPair.private)

        assertEquals(listOf(PemPrivateKey.Rsa(keyPair.private as java.security.interfaces.RSAPrivateCrtKey)),
            decodePemPrivateKeys(content.toByteArray()))
    }

    @Test
    fun `decodePemPrivateKeys - Decode every key a file holds`() {
        val content = pkcs8Pem(rsaKeyPair().private) + pkcs8Pem(rsaKeyPair().private)

        assertEquals(2, decodePemPrivateKeys(content.toByteArray())!!.size)
    }

    @Test
    fun `decodePemPrivateKeys - Read an Ed25519 key as unsupported`() {
        assertEquals(listOf(PemPrivateKey.Unsupported),
            decodePemPrivateKeys(pkcs8Pem(ed25519KeyPair().private).toByteArray()))
    }

    @Test
    fun `decodePemPrivateKeys - Read a key on secp256k1 as unsupported`() {
        val key = ecKeyPair("secp256k1").private

        assertEquals(listOf(PemPrivateKey.Unsupported), decodePemPrivateKeys(pkcs8Pem(key).toByteArray()))
        assertEquals(listOf(PemPrivateKey.Unsupported), decodePemPrivateKeys(traditionalPem(key).toByteArray()))
    }

    @Test
    fun `decodePemPrivateKeys - Read a key encrypted in PKCS#8 or under a Proc-Type header as encrypted`() {
        val key = rsaKeyPair().private
        val pkcs8 = pem(PemObject("ENCRYPTED PRIVATE KEY", byteArrayOf(1, 2, 3)))

        assertEquals(listOf(PemPrivateKey.Encrypted), decodePemPrivateKeys(pkcs8.toByteArray()))
        assertEquals(listOf(PemPrivateKey.Encrypted),
            decodePemPrivateKeys(traditionalPem(key, encrypted = true).toByteArray()))
    }

    @Test
    fun `decodePemPrivateKeys - Read a key block that does not decode as unsupported`() {
        val content = pem(PemObject("PRIVATE KEY", byteArrayOf(1, 2, 3))).toByteArray()

        assertEquals(listOf(PemPrivateKey.Unsupported), decodePemPrivateKeys(content))
    }

    @Test
    fun `decodePemPrivateKeys - Return null for a block that opens and never ends`() {
        val content = "-----BEGIN PRIVATE KEY-----\nAAAA\n".toByteArray()

        assertNull(decodePemPrivateKeys(content))
    }

    @Test
    fun `decodePemPrivateKeys - Decode no key from a file holding no PEM`() {
        assertEquals(emptyList<Any>(), decodePemPrivateKeys("not a key".toByteArray()))
    }
}
