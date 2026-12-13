package dev.chralpha.pixelxsim.core.adb

import dev.chralpha.pixelxsim.core.crypto.PairingAuth
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket

data class PairingPacketHeader(
    val version: Byte,
    val type: Byte,
    val payloadSize: Int,
) {
    fun validate() {
        require(version == VERSION)
        require(type == TYPE_SPAKE2_MSG || type == TYPE_PEER_INFO)
        require(payloadSize in 1..MAX_PAYLOAD_SIZE)
    }

    fun toByteArray(): ByteArray {
        validate()
        return ByteBuffer
            .allocate(6)
            .put(version)
            .put(type)
            .putInt(payloadSize)
            .array()
    }

    companion object {
        const val VERSION: Byte = 1
        const val TYPE_SPAKE2_MSG: Byte = 0
        const val TYPE_PEER_INFO: Byte = 1
        const val MAX_PEER_INFO_SIZE = 8192
        const val MAX_PAYLOAD_SIZE = 16384

        fun readFrom(input: DataInputStream): PairingPacketHeader =
            PairingPacketHeader(input.readByte(), input.readByte(), input.readInt()).also { it.validate() }
    }
}

data class PeerInfo(
    val type: Byte,
    val data: ByteArray,
) {
    fun toByteArray(): ByteArray {
        require(data.size <= PairingPacketHeader.MAX_PEER_INFO_SIZE - 1)
        return ByteArray(PairingPacketHeader.MAX_PEER_INFO_SIZE).also {
            it[0] = type
            data.copyInto(it, 1)
        }
    }

    companion object {
        const val TYPE_ADB_RSA_PUB_KEY: Byte = 0

        fun fromByteArray(bytes: ByteArray): PeerInfo {
            require(bytes.size == PairingPacketHeader.MAX_PEER_INFO_SIZE)
            return PeerInfo(bytes[0], bytes.copyOfRange(1, bytes.size))
        }
    }
}

class AdbPairingClient(
    private val host: String,
    private val port: Int,
    private val pairingCode: String,
    private val sslContext: SSLContext,
    private val adbPublicKey: ByteArray,
    private val keyMaterialExporter: (SSLSocket, String, Int) -> ByteArray,
) {
    fun pair(): PeerInfo {
        val tcp = Socket()
        try {
            tcp.connect(InetSocketAddress(host, port), 5000)
            tcp.soTimeout = 10000
            val tls = sslContext.socketFactory.createSocket(tcp, host, port, true) as SSLSocket
            tls.use {
                tls.enabledProtocols = arrayOf("TLSv1.3")
                tls.soTimeout = 10000
                tls.startHandshake()
                val exported = keyMaterialExporter(tls, "adb-label\u0000", 64)
                require(exported.size == 64) { "TLS exporter must return 64 bytes" }
                val auth = PairingAuth.createClient(pairingCode.toByteArray(Charsets.UTF_8) + exported)
                val input = DataInputStream(tls.inputStream)
                val output = DataOutputStream(tls.outputStream)

                fun send(
                    type: Byte,
                    payload: ByteArray,
                ) {
                    output.write(PairingPacketHeader(PairingPacketHeader.VERSION, type, payload.size).toByteArray())
                    output.write(payload)
                    output.flush()
                }

                fun receive(type: Byte): ByteArray {
                    val header = PairingPacketHeader.readFrom(input)
                    require(header.type == type) { "Unexpected pairing packet type" }
                    return ByteArray(header.payloadSize).also { input.readFully(it) }
                }
                send(PairingPacketHeader.TYPE_SPAKE2_MSG, auth.message)
                auth.processMessage(receive(PairingPacketHeader.TYPE_SPAKE2_MSG))
                send(PairingPacketHeader.TYPE_PEER_INFO, auth.encrypt(PeerInfo(0, adbPublicKey).toByteArray()))
                return PeerInfo.fromByteArray(auth.decrypt(receive(PairingPacketHeader.TYPE_PEER_INFO)))
            }
        } finally {
            tcp.close()
        }
    }
}
