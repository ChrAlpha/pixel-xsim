package dev.chralpha.pixelxsim.core.adb

import java.io.DataInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AdbMessage(
    val command: Int,
    val arg0: Int = 0,
    val arg1: Int = 0,
    val payload: ByteArray = byteArrayOf(),
    val checksum: Int = payload.sumOf { it.toInt() and 255 },
    val magic: Int = command xor -1,
) {
    fun validate() {
        require(payload.size <= AdbProtocol.MAX_PAYLOAD) { "ADB payload too large" }
        require(magic == command xor -1) { "Invalid ADB magic" }
        require(checksum == payload.sumOf { it.toInt() and 255 }) { "Invalid ADB checksum" }
    }

    fun toByteArray(): ByteArray {
        validate()
        return ByteBuffer
            .allocate(24 + payload.size)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putInt(command)
            .putInt(arg0)
            .putInt(arg1)
            .putInt(payload.size)
            .putInt(checksum)
            .putInt(magic)
            .put(payload)
            .array()
    }

    companion object {
        fun readFrom(input: DataInputStream): AdbMessage {
            val header = ByteArray(24).also { input.readFully(it) }
            val buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            val command = buffer.int
            val arg0 = buffer.int
            val arg1 = buffer.int
            val size = buffer.int
            require(size in 0..AdbProtocol.MAX_PAYLOAD) { "Invalid ADB payload size" }
            val checksum = buffer.int
            val magic = buffer.int
            require(magic == command xor -1) { "Invalid ADB magic" }
            val payload = ByteArray(size).also { input.readFully(it) }
            return AdbMessage(command, arg0, arg1, payload, checksum, magic).also { it.validate() }
        }
    }
}
