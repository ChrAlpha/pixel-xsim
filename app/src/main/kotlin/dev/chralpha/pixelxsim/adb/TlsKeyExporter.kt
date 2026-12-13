package dev.chralpha.pixelxsim.adb

import android.os.Build
import java.lang.reflect.Method
import javax.net.ssl.SSLSocket

object TlsKeyExporter {
    fun export(
        socket: SSLSocket,
        label: String,
        length: Int,
    ): ByteArray {
        require(length > 0)
        if (Build.VERSION.SDK_INT >= 35) {
            runCatching {
                val api = Class.forName("android.net.ssl.SSLSockets")
                val method: Method =
                    api.getMethod(
                        "exportKeyingMaterial",
                        SSLSocket::class.java,
                        String::class.java,
                        ByteArray::class.java,
                        Int::class.javaPrimitiveType,
                    )
                return method.invoke(null, socket, label, null, length) as ByteArray
            }
        }
        val conscrypt = Class.forName("com.android.org.conscrypt.Conscrypt")
        val method =
            conscrypt.getMethod(
                "exportKeyingMaterial",
                SSLSocket::class.java,
                String::class.java,
                ByteArray::class.java,
                Int::class.javaPrimitiveType,
            )
        return method.invoke(null, socket, label, null, length) as ByteArray
    }
}
