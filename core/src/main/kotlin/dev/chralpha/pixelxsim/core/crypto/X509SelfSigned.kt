package dev.chralpha.pixelxsim.core.crypto

import java.math.BigInteger
import java.security.KeyPair
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Minimal DER X.509v3 certificate using only public JCA APIs. */
object X509SelfSigned {
    fun generate(
        keyPair: KeyPair,
        commonName: String = "pixel-xsim",
        validityYears: Int = 25,
    ): X509Certificate {
        require(validityYears > 0)
        require(commonName.isNotEmpty())
        val algorithm = sequence(der(6, hex("2a864886f70d01010b")), der(5, byteArrayOf()))
        val name = sequence(der(0x31, sequence(der(6, hex("550403")), der(12, commonName.toByteArray(Charsets.UTF_8)))))
        val now = ZonedDateTime.now(ZoneOffset.UTC)
        val formatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss'Z'").withZone(ZoneOffset.UTC)

        fun time(value: ZonedDateTime): ByteArray = der(24, formatter.format(value).toByteArray(Charsets.US_ASCII))
        val serial = BigInteger(159, SecureRandom()).add(BigInteger.ONE)
        val tbs =
            sequence(
                der(0xa0, der(2, byteArrayOf(2))),
                der(2, serial.toByteArray()),
                algorithm,
                name,
                sequence(time(now.minusDays(1)), time(now.plusYears(validityYears.toLong()))),
                name,
                keyPair.public.encoded,
            )
        val signature =
            Signature.getInstance("SHA256withRSA").run {
                initSign(keyPair.private)
                update(tbs)
                sign()
            }
        val certificate = sequence(tbs, algorithm, der(3, byteArrayOf(0) + signature))
        return CertificateFactory
            .getInstance("X.509")
            .generateCertificate(certificate.inputStream()) as X509Certificate
    }

    private fun hex(value: String): ByteArray = value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun sequence(vararg elements: ByteArray): ByteArray =
        der(0x30, elements.fold(byteArrayOf()) { a, b -> a + b })

    private fun der(
        tag: Int,
        content: ByteArray,
    ): ByteArray {
        val length =
            if (content.size < 128) {
                byteArrayOf(content.size.toByte())
            } else {
                val bytes =
                    BigInteger
                        .valueOf(
                            content.size.toLong(),
                        ).toByteArray()
                        .dropWhile { it == 0.toByte() }
                        .toByteArray()
                byteArrayOf((128 or bytes.size).toByte()) + bytes
            }
        return byteArrayOf(tag.toByte()) + length + content
    }
}
