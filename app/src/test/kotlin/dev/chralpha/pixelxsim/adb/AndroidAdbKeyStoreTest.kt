package dev.chralpha.pixelxsim.adb

import dev.chralpha.pixelxsim.core.crypto.X509SelfSigned
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Principal
import java.security.cert.X509Certificate
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

class AndroidAdbKeyStoreTest {
    @Test fun presentsPairedCertificateDespiteUnrelatedRequestedIssuer() {
        val result = handshake(AndroidAdbKeyStore.createSslContext(clientPair.private, clientCert))

        result.client.getOrThrow()
        assertEquals(clientCert, result.server.getOrThrow())
    }

    @Test fun standardKeyManagerReproducesMissingClientCertificateWithSameIssuerMismatch() {
        val result = handshake(standardContext(clientPair, clientCert))

        assertTrue(result.client.exceptionOrNull() is SSLException)
        val serverFailure = result.server.exceptionOrNull()
        assertTrue(serverFailure is SSLHandshakeException)
        assertTrue(serverFailure!!.message.orEmpty().contains("Empty client certificate chain", ignoreCase = true))
    }

    @Test fun selectsRsaClientAliasRegardlessOfRequestedIssuers() {
        val manager = AndroidAdbKeyStore.AdbKeyManager(clientPair.private, clientCert)
        val engine = SSLContext.getDefault().createSSLEngine()
        val issuerLists = listOf(null, emptyArray(), arrayOf<Principal>(unrelatedCa.subjectX500Principal))
        val keyTypes =
            listOf(
                null,
                emptyArray(),
                arrayOf("RSA"),
                arrayOf("RSA_SIGN"),
                arrayOf("RSA_PSS"),
                arrayOf("rsa"),
                arrayOf("EC", "RSA"),
            )

        for (issuers in issuerLists) {
            for (types in keyTypes) {
                assertEquals("adb", manager.chooseClientAlias(types, issuers, null))
                assertEquals("adb", manager.chooseEngineClientAlias(types, issuers, engine))
            }
            for (type in listOf(null, "RSA", "RSA_SIGN", "RSA_PSS", "rsa")) {
                assertArrayEquals(arrayOf("adb"), manager.getClientAliases(type, issuers))
            }
        }
        assertArrayEquals(arrayOf(clientCert), manager.getCertificateChain("adb"))
        assertSame(clientPair.private, manager.getPrivateKey("adb"))
    }

    @Test fun rejectsNonRsaClientRequestsUnknownAliasesAndServerRequests() {
        val manager = AndroidAdbKeyStore.AdbKeyManager(clientPair.private, clientCert)
        val engine = SSLContext.getDefault().createSSLEngine()
        val issuers = arrayOf<Principal>(unrelatedCa.subjectX500Principal)

        for (type in listOf("EC", "DSA", "EdDSA", "")) {
            assertNull(manager.chooseClientAlias(arrayOf(type), issuers, null))
            assertNull(manager.chooseEngineClientAlias(arrayOf(type), issuers, engine))
            assertArrayEquals(emptyArray<String>(), manager.getClientAliases(type, issuers))
        }
        assertNull(manager.chooseClientAlias(arrayOf("EC", "DSA"), issuers, null))
        assertNull(manager.chooseEngineClientAlias(arrayOf("EC", "DSA"), issuers, engine))
        for (alias in listOf(null, "unknown", "")) {
            assertNull(manager.getCertificateChain(alias))
            assertNull(manager.getPrivateKey(alias))
        }
        assertNull(manager.getServerAliases("RSA", issuers))
        assertNull(manager.chooseServerAlias("RSA", issuers, null))
        assertNull(manager.chooseEngineServerAlias("RSA", issuers, engine))
    }

    private fun handshake(clientContext: SSLContext): HandshakeResult {
        assertEquals("CN=pixel-xsim", clientCert.issuerX500Principal.name)
        assertEquals("CN=unrelated-adbd-ca", unrelatedCa.subjectX500Principal.name)
        val serverContext = standardContext(serverPair, serverCert)
        val executor = Executors.newSingleThreadExecutor()
        try {
            (
                serverContext.serverSocketFactory.createServerSocket(
                    0,
                    1,
                    InetAddress.getLoopbackAddress(),
                ) as SSLServerSocket
            ).use { server ->
                server.enabledProtocols = arrayOf("TLSv1.3")
                server.needClientAuth = true
                server.soTimeout = 10_000
                val serverResult =
                    executor.submit(
                        Callable {
                            runCatching {
                                (server.accept() as SSLSocket).use { socket ->
                                    socket.soTimeout = 10_000
                                    socket.startHandshake()
                                    assertEquals("TLSv1.3", socket.session.protocol)
                                    val peer = socket.session.peerCertificates.first() as X509Certificate
                                    socket.outputStream.write(42)
                                    socket.outputStream.flush()
                                    peer
                                }
                            }
                        },
                    )
                val clientResult =
                    runCatching {
                        (
                            clientContext.socketFactory.createSocket(
                                server.inetAddress,
                                server.localPort,
                            ) as SSLSocket
                        ).use { socket ->
                            socket.soTimeout = 10_000
                            socket.enabledProtocols = arrayOf("TLSv1.3")
                            socket.startHandshake()
                            assertEquals("TLSv1.3", socket.session.protocol)
                            // Reading waits for the server to accept the client certificate, including TLS 1.3 alerts.
                            assertEquals(42, socket.inputStream.read())
                        }
                    }
                return HandshakeResult(clientResult, serverResult.get(15, TimeUnit.SECONDS))
            }
        } finally {
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(15, TimeUnit.SECONDS))
        }
    }

    private fun standardContext(
        pair: KeyPair,
        certificate: X509Certificate,
    ): SSLContext {
        val keyStore =
            KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null)
                setKeyEntry("adb", pair.private, CharArray(0), arrayOf(certificate))
            }
        val keyManagers =
            KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
                init(keyStore, CharArray(0))
            }
        val trustManager =
            object : X509TrustManager {
                override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf(unrelatedCa)

                override fun checkClientTrusted(
                    chain: Array<out X509Certificate>?,
                    authType: String?,
                ) = Unit

                override fun checkServerTrusted(
                    chain: Array<out X509Certificate>?,
                    authType: String?,
                ) = Unit
            }
        return SSLContext.getInstance("TLSv1.3").apply {
            init(keyManagers.keyManagers, arrayOf(trustManager), null)
        }
    }

    private data class HandshakeResult(
        val client: Result<Unit>,
        val server: Result<X509Certificate>,
    )

    companion object {
        private fun rsaPair(): KeyPair =
            KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

        private val clientPair = rsaPair()
        private val clientCert = X509SelfSigned.generate(clientPair, "pixel-xsim")
        private val serverPair = rsaPair()
        private val serverCert = X509SelfSigned.generate(serverPair, "adbd")
        private val unrelatedCa = X509SelfSigned.generate(rsaPair(), "unrelated-adbd-ca")
    }
}
