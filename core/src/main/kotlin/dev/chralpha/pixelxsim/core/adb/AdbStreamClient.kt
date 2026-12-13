package dev.chralpha.pixelxsim.core.adb

import dev.chralpha.pixelxsim.core.adb.AdbProtocol.A_AUTH
import dev.chralpha.pixelxsim.core.adb.AdbProtocol.A_CLSE
import dev.chralpha.pixelxsim.core.adb.AdbProtocol.A_CNXN
import dev.chralpha.pixelxsim.core.adb.AdbProtocol.A_OKAY
import dev.chralpha.pixelxsim.core.adb.AdbProtocol.A_OPEN
import dev.chralpha.pixelxsim.core.adb.AdbProtocol.A_STLS
import dev.chralpha.pixelxsim.core.adb.AdbProtocol.A_WRTE
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket

/** One synchronous shell stream at a time. */
class AdbStreamClient(
    private val host: String,
    private val port: Int,
    private val sslContext: SSLContext,
    private val adbPublicKey: ByteArray,
    private val tokenSigner: (ByteArray) -> ByteArray,
    private val requireTls: Boolean = true,
) : Closeable {
    private var socket: Socket? = null
    private var input: DataInputStream? = null
    private var connected = false
    private var nextLocalId = 1

    fun connect(
        connectTimeoutMs: Int = 5000,
        handshakeTimeoutMs: Int = 5000,
    ) {
        check(socket == null) { "ADB client already connected" }
        require(connectTimeoutMs > 0 && handshakeTimeoutMs > 0)
        val tcp = Socket()
        socket = tcp
        try {
            tcp.connect(InetSocketAddress(host, port), connectTimeoutMs)
            input = DataInputStream(tcp.inputStream)
            val deadline = System.nanoTime() + handshakeTimeoutMs * 1_000_000L
            send(AdbMessage(A_CNXN, AdbProtocol.A_VERSION, AdbProtocol.A_MAXDATA, "host::\u0000".toByteArray()))
            var signed = false
            var tlsStarted = false
            while (true) {
                val message = receive(deadline)
                check(!requireTls || tlsStarted || message.command !in listOf(A_CNXN, A_AUTH)) {
                    "ADB peer refused TLS upgrade"
                }
                when (message.command) {
                    A_CNXN -> {
                        connected = true
                        return
                    }
                    A_STLS -> {
                        check(!tlsStarted) { "Repeated ADB TLS upgrade" }
                        send(AdbMessage(A_STLS, AdbProtocol.A_STLS_VERSION))
                        val tls = sslContext.socketFactory.createSocket(tcp, host, port, true) as SSLSocket
                        socket = tls
                        tls.enabledProtocols = arrayOf("TLSv1.3")
                        tls.soTimeout = remainingMs(deadline)
                        tls.startHandshake()
                        input = DataInputStream(tls.inputStream)
                        tlsStarted = true
                    }
                    A_AUTH -> {
                        require(message.arg0 == AdbProtocol.ADB_AUTH_TOKEN) { "Unexpected ADB AUTH type" }
                        require(message.payload.size == 20) { "Invalid ADB AUTH token" }
                        val type = if (signed) AdbProtocol.ADB_AUTH_RSAPUBLICKEY else AdbProtocol.ADB_AUTH_SIGNATURE
                        val data = if (signed) adbPublicKey else tokenSigner(message.payload)
                        send(AdbMessage(A_AUTH, type, 0, data))
                        signed = true
                    }
                    else -> error("Unexpected ADB handshake command ${message.command}")
                }
            }
        } catch (failure: Exception) {
            close()
            throw failure
        }
    }

    fun execShell(
        command: String,
        timeoutMs: Int = 15000,
    ): String {
        check(connected) { "Connect ADB first" }
        require(timeoutMs > 0)
        require('\u0000' !in command)
        val destination = "shell:$command\u0000".toByteArray(Charsets.UTF_8)
        require(destination.size <= AdbProtocol.A_MAXDATA)
        val local = nextLocalId++
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        try {
            send(AdbMessage(A_OPEN, local, 0, destination))
            val bytes = ByteArrayOutputStream()
            var remote: Int? = null
            while (true) {
                val message = receive(deadline)
                require(message.arg1 == local) { "Unexpected ADB stream ID" }
                if (remote != null) require(message.arg0 == remote) { "Unexpected ADB remote stream ID" }
                when (message.command) {
                    A_OKAY -> remote = message.arg0
                    A_WRTE -> {
                        check(remote != null) { "ADB WRTE before OKAY" }
                        bytes.write(message.payload)
                        send(AdbMessage(A_OKAY, local, message.arg0))
                    }
                    A_CLSE -> {
                        send(AdbMessage(A_CLSE, local, message.arg0))
                        return bytes.toByteArray().toString(Charsets.UTF_8)
                    }
                    else -> error("Unexpected ADB stream command ${message.command}")
                }
            }
        } catch (failure: Exception) {
            close()
            throw failure
        }
    }

    private fun send(message: AdbMessage) {
        checkNotNull(socket).getOutputStream().apply {
            write(message.toByteArray())
            flush()
        }
    }

    private fun receive(deadline: Long): AdbMessage {
        checkNotNull(socket).soTimeout = remainingMs(deadline)
        val source = checkNotNull(input)
        val deadlineInput =
            object : InputStream() {
                override fun read(): Int {
                    checkNotNull(socket).soTimeout = remainingMs(deadline)
                    return source.read().also { remainingMs(deadline) }
                }

                override fun read(
                    bytes: ByteArray,
                    offset: Int,
                    length: Int,
                ): Int {
                    checkNotNull(socket).soTimeout = remainingMs(deadline)
                    return source.read(bytes, offset, length).also { remainingMs(deadline) }
                }
            }
        return AdbMessage.readFrom(DataInputStream(deadlineInput))
    }

    private fun remainingMs(deadline: Long): Int {
        val nanos = deadline - System.nanoTime()
        if (nanos <= 0) throw SocketTimeoutException("ADB operation timed out")
        return ((nanos + 999_999) / 1_000_000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    override fun close() {
        try {
            socket?.close()
        } finally {
            socket = null
            input = null
            connected = false
        }
    }
}
