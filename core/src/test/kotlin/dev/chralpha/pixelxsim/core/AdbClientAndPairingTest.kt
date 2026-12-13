package dev.chralpha.pixelxsim.core

import dev.chralpha.pixelxsim.core.adb.AdbMessage
import dev.chralpha.pixelxsim.core.adb.AdbPairingClient
import dev.chralpha.pixelxsim.core.adb.AdbProtocol
import dev.chralpha.pixelxsim.core.adb.AdbStreamClient
import dev.chralpha.pixelxsim.core.adb.PairingPacketHeader
import dev.chralpha.pixelxsim.core.adb.PeerInfo
import dev.chralpha.pixelxsim.core.crypto.AdbRsaSigner
import dev.chralpha.pixelxsim.core.crypto.PairingAuth
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.net.ssl.SSLSocket

class AdbClientAndPairingTest {
    @Test(timeout = 10000)
    fun plaintextConnectAndAuthAreRejectedByDefaultAndSocketIsClosed() {
        for (command in listOf(AdbProtocol.A_CNXN, AdbProtocol.A_AUTH)) {
            loopback(
                serve = { socket ->
                    val input = DataInputStream(socket.inputStream)
                    AdbMessage.readFrom(input)
                    write(socket, AdbMessage(command))
                    assertEquals(-1, input.read())
                },
                client = { port ->
                    AdbStreamClient(
                        "localhost",
                        port,
                        TlsFixture.context,
                        TlsFixture.publicKey,
                        { error("must not sign") },
                    ).use {
                        val failure = assertThrows(IllegalStateException::class.java) { it.connect() }
                        assertEquals("ADB peer refused TLS upgrade", failure.message)
                    }
                },
            )
        }
    }

    @Test(timeout = 30000)
    fun pairingOverRealTls13() {
        val exporterBytes = ByteArray(64) { (it + 1).toByte() }
        val server = TlsFixture.context.serverSocketFactory.createServerSocket(0, 1, InetAddress.getLoopbackAddress())
        loopback(
            server,
            serve = { socket ->
                val tls = socket as SSLSocket
                tls.enabledProtocols = arrayOf("TLSv1.3")
                tls.startHandshake()
                assertEquals("TLSv1.3", tls.session.protocol)
                val auth = PairingAuth.createServer("592781".toByteArray() + exporterBytes)
                val input = DataInputStream(tls.inputStream)
                val output = DataOutputStream(tls.outputStream)
                auth.processMessage(receivePairing(input, PairingPacketHeader.TYPE_SPAKE2_MSG))
                sendPairing(output, PairingPacketHeader.TYPE_SPAKE2_MSG, auth.message)
                val peer =
                    PeerInfo.fromByteArray(
                        auth.decrypt(receivePairing(input, PairingPacketHeader.TYPE_PEER_INFO)),
                    )
                assertEquals(PeerInfo.TYPE_ADB_RSA_PUB_KEY, peer.type)
                assertArrayEquals(TlsFixture.publicKey, peer.data.copyOf(TlsFixture.publicKey.size))
                assertEquals(0, peer.data.drop(TlsFixture.publicKey.size).count { it != 0.toByte() })
                sendPairing(
                    output,
                    PairingPacketHeader.TYPE_PEER_INFO,
                    auth.encrypt(PeerInfo(1, "device-guid".toByteArray()).toByteArray()),
                )
                assertEquals(-1, input.read())
            },
            client = { port ->
                var exported = false
                val peer =
                    AdbPairingClient(
                        "localhost",
                        port,
                        "592781",
                        TlsFixture.context,
                        TlsFixture.publicKey,
                    ) { socket, label, size ->
                        assertEquals("TLSv1.3", socket.session.protocol)
                        assertEquals("adb-label\u0000", label)
                        assertEquals(64, size)
                        exported = true
                        exporterBytes
                    }.pair()
                org.junit.Assert.assertTrue(exported)
                assertEquals(1.toByte(), peer.type)
                assertEquals(
                    "device-guid",
                    peer.data
                        .takeWhile { it != 0.toByte() }
                        .toByteArray()
                        .toString(Charsets.UTF_8),
                )
            },
        )
    }

    @Test(timeout = 30000)
    fun stlsUpgradeAndTwoShellStreams() {
        loopback(
            serve = { tcp ->
                val input = DataInputStream(tcp.inputStream)
                val cnxn = AdbMessage.readFrom(input)
                assertEquals(AdbProtocol.A_CNXN, cnxn.command)
                assertEquals("host::\u0000", cnxn.payload.toString(Charsets.UTF_8))
                write(tcp, AdbMessage(AdbProtocol.A_STLS, AdbProtocol.A_STLS_VERSION))
                val stls = AdbMessage.readFrom(input)
                assertEquals(AdbProtocol.A_STLS, stls.command)
                assertEquals(AdbProtocol.A_STLS_VERSION, stls.arg0)
                val tls = TlsFixture.context.socketFactory.createSocket(tcp, "localhost", tcp.port, false) as SSLSocket
                tls.use {
                    tls.useClientMode = false
                    tls.enabledProtocols = arrayOf("TLSv1.3")
                    tls.startHandshake()
                    assertEquals("TLSv1.3", tls.session.protocol)
                    write(tls, AdbMessage(AdbProtocol.A_CNXN, AdbProtocol.A_VERSION, AdbProtocol.A_MAXDATA))
                    serveShell(tls, 1)
                    serveShell(tls, 2)
                    assertEquals(-1, tls.inputStream.read())
                }
            },
            client = { port ->
                newClient(port).use {
                    it.connect()
                    assertEquals("ok\n", it.execShell("echo ok"))
                    assertEquals("ok\n", it.execShell("echo ok"))
                }
            },
        )
    }

    @Test(timeout = 30000)
    fun legacyAuthSignatureAndPublicKeyFallback() {
        for (fallback in listOf(false, true)) {
            loopback(
                serve = { socket ->
                    val input = DataInputStream(socket.inputStream)
                    assertEquals(AdbProtocol.A_CNXN, AdbMessage.readFrom(input).command)
                    val token = ByteArray(20) { it.toByte() }
                    write(socket, AdbMessage(AdbProtocol.A_AUTH, AdbProtocol.ADB_AUTH_TOKEN, 0, token))
                    val signature = AdbMessage.readFrom(input)
                    assertEquals(AdbProtocol.ADB_AUTH_SIGNATURE, signature.arg0)
                    val digestInfo =
                        Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
                            init(Cipher.DECRYPT_MODE, TlsFixture.keyPair.public)
                            doFinal(signature.payload)
                        }
                    assertArrayEquals("3021300906052b0e03021a05000414".hex() + token, digestInfo)
                    if (fallback) {
                        write(socket, AdbMessage(AdbProtocol.A_AUTH, AdbProtocol.ADB_AUTH_TOKEN, 0, token))
                        val publicKey = AdbMessage.readFrom(input)
                        assertEquals(AdbProtocol.ADB_AUTH_RSAPUBLICKEY, publicKey.arg0)
                        assertArrayEquals(TlsFixture.publicKey, publicKey.payload)
                    }
                    write(socket, AdbMessage(AdbProtocol.A_CNXN, AdbProtocol.A_VERSION, AdbProtocol.A_MAXDATA))
                    serveShell(socket, 1)
                },
                client = { port ->
                    newClient(port, requireTls = false).use {
                        it.connect()
                        assertEquals("ok\n", it.execShell("echo ok"))
                    }
                },
            )
        }
    }

    @Test
    fun wireBoundsChecksumsAndTruncation() {
        val message = AdbMessage(AdbProtocol.A_WRTE, 1, 2, byteArrayOf(0, -1, -128))
        assertEquals(383, message.checksum)
        val encoded = message.toByteArray()
        assertArrayEquals(message.payload, AdbMessage.readFrom(DataInputStream(encoded.inputStream())).payload)
        val badMagic = encoded.copyOf().also { it[20] = (it[20].toInt() xor 1).toByte() }
        assertThrows(IllegalArgumentException::class.java) {
            AdbMessage.readFrom(DataInputStream(badMagic.inputStream()))
        }
        val badChecksum = encoded.copyOf().also { it[24] = 1 }
        assertThrows(IllegalArgumentException::class.java) {
            AdbMessage.readFrom(DataInputStream(badChecksum.inputStream()))
        }
        val oversize = encoded.copyOf(24).also { it[15] = 0x7f }
        assertThrows(IllegalArgumentException::class.java) {
            AdbMessage.readFrom(DataInputStream(oversize.inputStream()))
        }
        assertThrows(EOFException::class.java) {
            AdbMessage.readFrom(DataInputStream(encoded.copyOf(25).inputStream()))
        }
        assertThrows(IllegalArgumentException::class.java) { PairingPacketHeader(2, 0, 32).toByteArray() }
        assertThrows(IllegalArgumentException::class.java) { PairingPacketHeader(1, 2, 32).toByteArray() }
        assertThrows(IllegalArgumentException::class.java) { PairingPacketHeader(1, 0, 16385).toByteArray() }
        assertThrows(IllegalArgumentException::class.java) { PeerInfo(0, ByteArray(8192)).toByteArray() }
        assertThrows(IllegalArgumentException::class.java) { PeerInfo.fromByteArray(ByteArray(8191)) }
    }

    @Test(timeout = 30000)
    fun fragmentedHeadersAndPayloadsRespectOperationDeadlines() {
        for (shell in listOf(false, true)) {
            for (payload in listOf(false, true)) {
                loopback(
                    serve = { socket ->
                        val input = DataInputStream(socket.inputStream)
                        assertEquals(AdbProtocol.A_CNXN, AdbMessage.readFrom(input).command)
                        val bytes =
                            if (shell) {
                                write(socket, AdbMessage(AdbProtocol.A_CNXN))
                                val open = AdbMessage.readFrom(input)
                                write(socket, AdbMessage(AdbProtocol.A_OKAY, 42, open.arg0))
                                if (payload) {
                                    AdbMessage(AdbProtocol.A_WRTE, 42, open.arg0, ByteArray(24)).toByteArray()
                                } else {
                                    AdbMessage(AdbProtocol.A_CLSE, 42, open.arg0).toByteArray()
                                }
                            } else {
                                AdbMessage(AdbProtocol.A_CNXN, payload = if (payload) ByteArray(24) else byteArrayOf())
                                    .toByteArray()
                            }
                        if (payload) socket.outputStream.write(bytes, 0, 24)
                        try {
                            for (index in (if (payload) 24 else 0) until bytes.size) {
                                socket.outputStream.write(bytes[index].toInt())
                                socket.outputStream.flush()
                                Thread.sleep(30)
                            }
                        } catch (_: java.io.IOException) {
                            // The client closes the connection when its deadline expires.
                        }
                    },
                    client = { port ->
                        newClient(port, requireTls = false).use {
                            if (shell) it.connect()
                            val start = System.nanoTime()
                            assertThrows(java.net.SocketTimeoutException::class.java) {
                                if (shell) it.execShell("true", 200) else it.connect(1000, 200)
                            }
                            val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
                            org.junit.Assert.assertTrue("deadline took $elapsed ms", elapsed < 600)
                            assertThrows(IllegalStateException::class.java) { it.execShell("true") }
                        }
                    },
                )
            }
        }
    }

    @Test(timeout = 30000)
    fun timelyFragmentedResponsesSucceed() {
        loopback(
            serve = { socket ->
                val input = DataInputStream(socket.inputStream)
                AdbMessage.readFrom(input)
                for (byte in AdbMessage(AdbProtocol.A_CNXN).toByteArray()) {
                    socket.outputStream.write(byte.toInt())
                    socket.outputStream.flush()
                    Thread.sleep(2)
                }
                serveShell(socket, 1)
            },
            client = { port ->
                newClient(port, requireTls = false).use {
                    it.connect(1000, 2000)
                    assertEquals("ok\n", it.execShell("echo ok"))
                }
            },
        )
    }

    private fun serveShell(
        socket: Socket,
        expectedLocal: Int,
    ) {
        val input = DataInputStream(socket.inputStream)
        val open = AdbMessage.readFrom(input)
        assertEquals(AdbProtocol.A_OPEN, open.command)
        assertEquals(expectedLocal, open.arg0)
        assertEquals(0, open.arg1)
        assertEquals("shell:echo ok\u0000", open.payload.toString(Charsets.UTF_8))
        write(socket, AdbMessage(AdbProtocol.A_OKAY, 42, open.arg0))
        for (part in listOf("ok", "\n")) {
            write(socket, AdbMessage(AdbProtocol.A_WRTE, 42, open.arg0, part.toByteArray()))
            val ack = AdbMessage.readFrom(input)
            assertEquals(AdbProtocol.A_OKAY, ack.command)
            assertEquals(open.arg0, ack.arg0)
            assertEquals(42, ack.arg1)
        }
        write(socket, AdbMessage(AdbProtocol.A_CLSE, 42, open.arg0))
        val close = AdbMessage.readFrom(input)
        assertEquals(AdbProtocol.A_CLSE, close.command)
        assertEquals(open.arg0, close.arg0)
        assertEquals(42, close.arg1)
    }

    private fun newClient(
        port: Int,
        requireTls: Boolean = true,
    ): AdbStreamClient =
        AdbStreamClient("localhost", port, TlsFixture.context, TlsFixture.publicKey, {
            AdbRsaSigner.signToken(TlsFixture.keyPair.private, it)
        }, requireTls = requireTls)

    private fun write(
        socket: Socket,
        message: AdbMessage,
    ) {
        socket.outputStream.write(message.toByteArray())
        socket.outputStream.flush()
    }

    private fun receivePairing(
        input: DataInputStream,
        type: Byte,
    ): ByteArray {
        val header = PairingPacketHeader.readFrom(input)
        assertEquals(type, header.type)
        return ByteArray(header.payloadSize).also { input.readFully(it) }
    }

    private fun sendPairing(
        output: DataOutputStream,
        type: Byte,
        data: ByteArray,
    ) {
        output.write(PairingPacketHeader(1, type, data.size).toByteArray())
        output.write(data)
        output.flush()
    }

    private fun loopback(
        server: ServerSocket = ServerSocket(0, 1, InetAddress.getLoopbackAddress()),
        serve: (Socket) -> Unit,
        client: (Int) -> Unit,
    ) {
        val executor = Executors.newSingleThreadExecutor()
        server.soTimeout = 10000
        val task =
            executor.submit {
                server.accept().use { socket ->
                    socket.soTimeout = 10000
                    serve(socket)
                }
            }
        try {
            server.use {
                client(server.localPort)
                task.get(15, TimeUnit.SECONDS)
            }
        } finally {
            server.close()
            task.cancel(true)
            executor.shutdownNow()
        }
    }
}
