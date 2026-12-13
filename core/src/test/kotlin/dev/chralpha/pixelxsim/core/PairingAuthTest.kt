package dev.chralpha.pixelxsim.core

import dev.chralpha.pixelxsim.core.crypto.HkdfSha256
import dev.chralpha.pixelxsim.core.crypto.PairingAuth
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class PairingAuthTest {
    @Test
    fun rfc5869CaseOne() {
        val ikm = ByteArray(22) { 0x0b }
        val salt = "000102030405060708090a0b0c".hex()
        val info = "f0f1f2f3f4f5f6f7f8f9".hex()
        val prk = HkdfSha256.extract(ikm, salt)
        assertArrayEquals("077709362c2e32df0ddc3f0dc47bba6390b6c73bb50f9c3122ec844ad7c2b3e5".hex(), prk)
        assertArrayEquals(
            (
                "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf" +
                    "34007208d5b887185865"
            ).hex(),
            HkdfSha256.expand(prk, info, 42),
        )
        assertArrayEquals(HkdfSha256.extract(ikm, null), HkdfSha256.extract(ikm, byteArrayOf()))
        assertThrows(IllegalArgumentException::class.java) { HkdfSha256.expand(prk, info, 8161) }
    }

    @Test
    fun clientServerMultipleMessagesAndCounters() {
        val password = "592781".toByteArray() + ByteArray(64) { it.toByte() }
        val client = PairingAuth.createClient(password)
        val server = PairingAuth.createServer(password)
        client.processMessage(server.message)
        server.processMessage(client.message)
        var previous = byteArrayOf()
        repeat(5) {
            val plain = "same message".toByteArray()
            val encrypted = client.encrypt(plain)
            assertFalse(previous.contentEquals(encrypted))
            assertArrayEquals(plain, server.decrypt(encrypted))
            assertArrayEquals(plain, client.decrypt(server.encrypt(plain)))
            previous = encrypted
        }
        val altered = client.encrypt("tamper".toByteArray()).also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertThrows(AEADBadTagException::class.java) { server.decrypt(altered) }
    }

    @Test
    fun counterIvMatchesIndependentAesGcm() {
        val client = PairingAuth.createClient("000000".toByteArray())
        val peer =
            dev.chralpha.pixelxsim.core.crypto.Spake2Context(
                dev.chralpha.pixelxsim.core.crypto.Spake2Role.BOB,
                PairingAuth.SERVER_NAME,
                PairingAuth.CLIENT_NAME,
            )
        val peerMessage = peer.generateMessage("000000".toByteArray())
        val key = HkdfSha256.deriveKey(peer.processMessage(client.message), null, PairingAuth.HKDF_INFO, 16)
        client.processMessage(peerMessage)
        repeat(3) { seq ->
            val iv =
                ByteBuffer
                    .allocate(12)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .putLong(seq.toLong())
                    .array()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            assertArrayEquals(cipher.doFinal(byteArrayOf(1, 2, 3)), client.encrypt(byteArrayOf(1, 2, 3)))
        }
    }
}
