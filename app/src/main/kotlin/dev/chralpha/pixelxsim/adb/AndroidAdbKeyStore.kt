package dev.chralpha.pixelxsim.adb

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import dev.chralpha.pixelxsim.core.crypto.AndroidPubkey
import dev.chralpha.pixelxsim.core.crypto.X509SelfSigned
import java.io.ByteArrayInputStream
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

class AndroidAdbKeyStore(
    context: Context,
) {
    private val preferences = context.getSharedPreferences("xsim_adb_keys", Context.MODE_PRIVATE)

    data class Keys(
        val privateKey: PrivateKey,
        val certificate: X509Certificate,
    ) {
        val publicKeyBytes: ByteArray get() =
            AndroidPubkey.encode(
                certificate.publicKey as java.security.interfaces.RSAPublicKey,
            )
    }

    @Synchronized
    fun loadOrCreate(): Keys {
        val cert = preferences.getString(CERT, null)
        val privateKey = preferences.getString(PRIVATE_KEY, null)
        if (cert != null && privateKey != null) {
            runCatching {
                val certificate =
                    CertificateFactory.getInstance("X.509").generateCertificate(
                        Base64.decode(cert, Base64.NO_WRAP).inputStream(),
                    ) as X509Certificate
                val encoded = Base64.decode(privateKey, Base64.NO_WRAP)
                val decoded = decryptIfNeeded(encoded)
                Keys(
                    java.security.KeyFactory
                        .getInstance(
                            "RSA",
                        ).generatePrivate(java.security.spec.PKCS8EncodedKeySpec(decoded)),
                    certificate,
                )
            }.getOrNull()?.let { return it }
        }
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val certificate = X509SelfSigned.generate(pair, "pixel-xsim")
        val privateEncoded = pair.private.encoded
        val encrypted = runCatching { encrypt(privateEncoded) }.getOrNull()
        preferences.edit {
            putString(CERT, Base64.encodeToString(certificate.encoded, Base64.NO_WRAP))
            putString(PRIVATE_KEY, Base64.encodeToString(encrypted ?: privateEncoded, Base64.NO_WRAP))
            putBoolean(ENCRYPTED, encrypted != null)
        }
        return Keys(pair.private, certificate)
    }

    fun createSslContext(keys: Keys): SSLContext {
        val keyStore =
            KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null)
                setKeyEntry("adb", keys.privateKey, CharArray(0), arrayOf(keys.certificate))
            }
        val keyManagers =
            KeyManagerFactory
                .getInstance(KeyManagerFactory.getDefaultAlgorithm())
                .apply {
                    init(keyStore, CharArray(0))
                }.keyManagers
        val trust =
            arrayOf<TrustManager>(
                object : X509TrustManager {
                    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

                    override fun checkClientTrusted(
                        chain: Array<out X509Certificate>?,
                        authType: String?,
                    ) = Unit

                    override fun checkServerTrusted(
                        chain: Array<out X509Certificate>?,
                        authType: String?,
                    ) = Unit
                },
            )
        return SSLContext.getInstance("TLSv1.3").apply { init(keyManagers, trust, null) }
    }

    private fun encrypt(value: ByteArray): ByteArray {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key =
            keyStore.getKey(KEY_ALIAS, null) as? SecretKey ?: KeyGenerator
                .getInstance(
                    KeyProperties.KEY_ALGORITHM_AES,
                    "AndroidKeyStore",
                ).run {
                    init(
                        KeyGenParameterSpec
                            .Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                            .setBlockModes(
                                KeyProperties.BLOCK_MODE_GCM,
                            ).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .setKeySize(256)
                            .build(),
                    )
                    generateKey()
                }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        val iv = cipher.iv
        return byteArrayOf(iv.size.toByte()) + iv + cipher.doFinal(value)
    }

    private fun decryptIfNeeded(value: ByteArray): ByteArray {
        if (!preferences.getBoolean(ENCRYPTED, false)) return value
        val size = value.first().toInt() and 255
        val key = (KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(KEY_ALIAS, null) as SecretKey)
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, value.copyOfRange(1, 1 + size)))
            doFinal(value.copyOfRange(1 + size, value.size))
        }
    }

    companion object {
        private const val KEY_ALIAS = "pixel-xsim-adb-key-encryption"
        private const val CERT = "certificate"
        private const val PRIVATE_KEY = "private_key"
        private const val ENCRYPTED = "private_key_encrypted"
    }
}
