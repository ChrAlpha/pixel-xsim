package dev.chralpha.pixelxsim.core

import dev.chralpha.pixelxsim.core.crypto.AdbRsaSigner
import dev.chralpha.pixelxsim.core.crypto.AndroidPubkey
import dev.chralpha.pixelxsim.core.crypto.Ed25519
import dev.chralpha.pixelxsim.core.crypto.X509SelfSigned
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import javax.crypto.Cipher
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

internal object TlsFixture {
    val keyPair: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    val certificate: X509Certificate = X509SelfSigned.generate(keyPair)
    val publicKey: ByteArray = AndroidPubkey.encode(keyPair.public as RSAPublicKey, "loopback")
    val context: SSLContext =
        run {
            val password = "test-only".toCharArray()
            val store =
                KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                    load(null, null)
                    setKeyEntry("test", keyPair.private, password, arrayOf(certificate))
                }
            val managers =
                KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
                    init(store, password)
                }
            // Trust is deliberately restricted to this loopback fixture's generated certificate.
            val trust =
                object : X509TrustManager {
                    override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf(certificate)

                    override fun checkClientTrusted(
                        chain: Array<X509Certificate>,
                        authType: String,
                    ) {
                        require(chain.first().publicKey == keyPair.public)
                    }

                    override fun checkServerTrusted(
                        chain: Array<X509Certificate>,
                        authType: String,
                    ) {
                        require(chain.first().publicKey == keyPair.public)
                    }
                }
            SSLContext.getInstance("TLSv1.3").apply {
                init(managers.keyManagers, arrayOf<TrustManager>(trust), null)
            }
        }
}

class X509AndPubkeyTest {
    @Test
    fun certificateParsesAndVerifies() {
        val cert = TlsFixture.certificate
        val parsed =
            CertificateFactory
                .getInstance("X.509")
                .generateCertificate(cert.encoded.inputStream()) as X509Certificate
        parsed.verify(TlsFixture.keyPair.public)
        parsed.checkValidity()
        assertEquals(3, parsed.version)
        assertEquals("CN=pixel-xsim", parsed.subjectX500Principal.name)
        assertEquals(parsed.subjectX500Principal, parsed.issuerX500Principal)
        val custom = X509SelfSigned.generate(TlsFixture.keyPair, "custom, CN=你好", 1)
        custom.verify(TlsFixture.keyPair.public)
        assertTrue(custom.notAfter.after(custom.notBefore))
    }

    @Test
    fun exactAndroidMontgomeryStruct() {
        val encoded = AndroidPubkey.encode(TlsFixture.keyPair.public as RSAPublicKey, "name").toString(Charsets.UTF_8)
        assertTrue(encoded.endsWith(" name\u0000"))
        val bytes = Base64.getDecoder().decode(encoded.substringBefore(' '))
        assertEquals(524, bytes.size)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(64, buffer.int)
        val n0inv = buffer.int.toLong() and 0xffff_ffffL
        val modulus = Ed25519.fromLittleEndian(ByteArray(256).also { buffer.get(it) })
        val rr = Ed25519.fromLittleEndian(ByteArray(256).also { buffer.get(it) })
        val exponent = buffer.int.toLong() and 0xffff_ffffL
        val publicKey = TlsFixture.keyPair.public as RSAPublicKey
        val word = BigInteger.ONE.shiftLeft(32)
        assertEquals(publicKey.modulus, modulus)
        assertEquals(word - BigInteger.ONE, modulus.multiply(BigInteger.valueOf(n0inv)).mod(word))
        assertEquals(BigInteger.ONE.shiftLeft(4096).mod(modulus), rr)
        assertEquals(publicKey.publicExponent.toLong(), exponent)
    }

    @Test
    fun legacySignatureContainsOriginalDigestNotRehashedToken() {
        val token = ByteArray(20) { (it * 13).toByte() }
        val signature = AdbRsaSigner.signToken(TlsFixture.keyPair.private, token)
        assertEquals(256, signature.size)
        val decrypted =
            Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
                init(Cipher.DECRYPT_MODE, TlsFixture.keyPair.public)
                doFinal(signature)
            }
        assertArrayEquals("3021300906052b0e03021a05000414".hex() + token, decrypted)
    }
}
