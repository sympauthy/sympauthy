package com.sympauthy.platform.ssl

import com.sympauthy.platform.ssl.CertificatePair.Companion.KEY_ALIAS
import com.sympauthy.platform.ssl.CertificatePair.Companion.KEY_STORE_PASSWORD
import com.sympauthy.platform.ssl.TestCertificates.certificateOf
import com.sympauthy.platform.ssl.TestCertificates.ecKeyPair
import com.sympauthy.platform.ssl.TestCertificates.rsaKeyPair
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class CertificatePairTest {

    @Test
    fun `isKeyOf - Accept the key of an RSA certificate and of an ECDSA certificate`() {
        val rsa = rsaKeyPair()
        val ec = ecKeyPair()

        assertTrue(rsa.private.isKeyOf(certificateOf(rsa)))
        assertTrue(ec.private.isKeyOf(certificateOf(ec)))
    }

    @Test
    fun `isKeyOf - Refuse the key of another certificate, of either algorithm`() {
        val certificate = certificateOf(rsaKeyPair())

        assertFalse(rsaKeyPair().private.isKeyOf(certificate))
        assertFalse(ecKeyPair().private.isKeyOf(certificate))
        assertFalse(ecKeyPair().private.isKeyOf(certificateOf(ecKeyPair())))
    }

    @Test
    fun `selfSigned - Generate a certificate valid from now, signed by its own key`() {
        val now = Instant.now()

        val pair = CertificatePair.selfSigned(now)

        assertTrue(pair.key.isKeyOf(pair.certificate))
        pair.certificate.verify(pair.certificate.publicKey)
        pair.certificate.checkValidity()
    }

    @Test
    fun `toKeyStore - Hold the key and its chain under the alias and password the listener reads`() {
        val keyPair = rsaKeyPair()
        val chain = listOf(certificateOf(keyPair, serial = 1), certificateOf(rsaKeyPair(), serial = 2))

        val store = CertificatePair(chain, keyPair.private).toKeyStore()

        assertEquals(keyPair.private, store.getKey(KEY_ALIAS, KEY_STORE_PASSWORD.toCharArray()))
        assertEquals(chain, store.getCertificateChain(KEY_ALIAS).toList())
    }

    @Test
    fun `isSameAs - Tell a pair holding another chain from one holding the same`() {
        val keyPair = rsaKeyPair()
        val certificate = certificateOf(keyPair)
        val pair = CertificatePair(listOf(certificate), keyPair.private)

        assertTrue(pair.isSameAs(CertificatePair(listOf(certificate), keyPair.private)))
        assertFalse(pair.isSameAs(CertificatePair(listOf(certificate, certificateOf(rsaKeyPair())), keyPair.private)))
    }
}
