package dev.chralpha.pixelxsim.core

import dev.chralpha.pixelxsim.core.crypto.Ed25519
import dev.chralpha.pixelxsim.core.crypto.PairingAuth
import dev.chralpha.pixelxsim.core.crypto.Spake2Context
import dev.chralpha.pixelxsim.core.crypto.Spake2Role
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

internal fun String.hex(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()

class Spake2Test {
    private data class Vector(
        val password: String,
        val alicePrivate: String,
        val bobPrivate: String,
        val aliceMessage: String,
        val bobMessage: String,
        val key: String,
    )

    @Test
    fun boringSslGroundTruthVectors() {
        val alicePrivate = "a0a00dfc3e52fd7550e3d47331834e67a4cd088aa68c43e734099f85626eac57"
        val bobPrivate = "88c7ad2098dd340b131a585ef0027c5715e38aa1793a78dec1ac99654eda750f"
        val vectors =
            listOf(
                Vector(
                    "353932373831e63dd959651c211600f3b6561d0b9d90af09d0a4a453ee2059a480cc7c5a94d4" +
                        "d48933f9fff5fe43317d52fa7bff8f8bc4f3488b8007330fec7c7edc91c20e5d",
                    alicePrivate,
                    bobPrivate,
                    "be96692a0745210c722fcc2adc0126fd432f7b442b414d86106d51083e9e214e",
                    "e2881a6155cf2373b31f42eb9dea96a5eb861fc4ca620ed729f107724cfaaec6",
                    "4741fa5db6785a2e33cd132d9dbea3e2e97b1abef256f89f90eea67aa8a301822" +
                        "a14329d7579e610b511bb7c1ac2b856157013021cf7a23c6851596f038b1523",
                ),
                Vector(
                    "303030303030",
                    alicePrivate,
                    bobPrivate,
                    "e96929cdae86caabb05ea982900c28a9b6313e5cf69f2b44563301b710ffa3a2",
                    "ad59784d40f40a9aaa468b0881005b2395633c6ff95f82da3915d37d3ff8fdae",
                    "e559e9aa6b64962a0772dc8b1de52f6854e5cefbd8e5234ffb68d1410a3c48c0" +
                        "1386b80870ea571034eb3f2519a746d3bac125affaa2fa3230028a3e0a78a8f1",
                ),
                Vector(
                    "3939393939392d746c732d6b65792d6d6174657269616c2d73616d706c65",
                    "4004945ffe71e2948e186d34762de6703581810275e786482019c9d537b3324d",
                    "186e7450f3e3dfd09785a4c126bcbed6856243bbe7f30f3311d534a78d496617",
                    "2724926b7c39c4092c6bbabd459a3483121c5eac3f18655caf520a64bb09af00",
                    "fe7d40a7e0fd9f937a2716bc82e8c7ce21f153d5a6e32f45d7938073b7b548c4",
                    "ddfe9c2a0a3e453ac9ad06e295055c42f42e17015689832db90075de3980b2a58" +
                        "7e6d56ee972ea096d929fa7aca2e0dffe199b55ed98d806a84e4a493ae4c081",
                ),
            )
        for (v in vectors) {
            val alice = alice()
            val bob = bob()
            val a = alice.generateMessage(v.password.hex(), v.alicePrivate.hex())
            val b = bob.generateMessage(v.password.hex(), v.bobPrivate.hex())
            assertArrayEquals(v.aliceMessage.hex(), a)
            assertArrayEquals(v.bobMessage.hex(), b)
            assertArrayEquals(v.key.hex(), alice.processMessage(b))
            assertArrayEquals(v.key.hex(), bob.processMessage(a))
        }
    }

    @Test
    fun randomRoundTrips() {
        repeat(8) {
            val alice = alice()
            val bob = bob()
            val password = "592781-$it".toByteArray()
            val a = alice.generateMessage(password)
            val b = bob.generateMessage(password)
            assertArrayEquals(alice.processMessage(b), bob.processMessage(a))
        }
    }

    @Test
    fun wrongPasswordAndNamesDoNotAgree() {
        for (wrongName in listOf(false, true)) {
            val alice = alice()
            val bob =
                if (wrongName) {
                    Spake2Context(Spake2Role.BOB, "wrong server".toByteArray(), PairingAuth.CLIENT_NAME)
                } else {
                    bob()
                }
            val a = alice.generateMessage("000000".toByteArray())
            val b = bob.generateMessage((if (wrongName) "000000" else "000001").toByteArray())
            assertFalse(alice.processMessage(b).contentEquals(bob.processMessage(a)))
        }
    }

    @Test
    fun corruptMessageRejectedOrMismatches() {
        val alice = alice()
        val bob = bob()
        val a = alice.generateMessage("000000".toByteArray())
        val b = bob.generateMessage("000000".toByteArray())
        b[0] = (b[0].toInt() xor 1).toByte()
        val aliceKey =
            try {
                alice.processMessage(b)
            } catch (_: IllegalArgumentException) {
                return
            }
        assertFalse(aliceKey.contentEquals(bob.processMessage(a)))
    }

    @Test
    fun pointCanonicalEncodingAndProtocolStates() {
        assertThrows(IllegalArgumentException::class.java) {
            Ed25519.decodePoint(Ed25519.toLittleEndian(Ed25519.P))
        }
        assertThrows(IllegalArgumentException::class.java) { Ed25519.decodePoint(ByteArray(31)) }
        val badSign =
            ByteArray(32).also {
                it[0] = 1
                it[31] = 0x80.toByte()
            }
        assertThrows(IllegalArgumentException::class.java) { Ed25519.decodePoint(badSign) }
        val alice = alice()
        assertThrows(IllegalStateException::class.java) { alice.processMessage(ByteArray(32)) }
        alice.generateMessage(byteArrayOf())
        assertThrows(IllegalStateException::class.java) { alice.generateMessage(byteArrayOf()) }
        assertThrows(IllegalArgumentException::class.java) { alice.processMessage(ByteArray(31)) }
        assertArrayEquals(
            Ed25519.encodePoint(Ed25519.IDENTITY),
            Ed25519.encodePoint(Ed25519.scalarMultBase(Ed25519.L)),
        )
        val value =
            java.math.BigInteger.ONE
                .shiftLeft(511)
        org.junit.Assert.assertEquals(value, Ed25519.fromLittleEndian(Ed25519.toLittleEndian(value, 64)))
    }

    private fun alice(): Spake2Context =
        Spake2Context(Spake2Role.ALICE, PairingAuth.CLIENT_NAME, PairingAuth.SERVER_NAME)

    private fun bob(): Spake2Context = Spake2Context(Spake2Role.BOB, PairingAuth.SERVER_NAME, PairingAuth.CLIENT_NAME)
}
