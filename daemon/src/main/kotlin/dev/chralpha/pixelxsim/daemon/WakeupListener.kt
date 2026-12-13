package dev.chralpha.pixelxsim.daemon

import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class WakeupListener(
    private val onWakeup: () -> Unit,
    private val minIntervalMs: Long = 1500L,
) : Closeable {
    private val running = AtomicBoolean(true)
    private val executor = Executors.newSingleThreadExecutor()
    private val server: ServerSocket
    private val thread: Thread

    @Volatile private var lastWakeup = 0L
    val port: Int get() = server.localPort

    init {
        var bound: ServerSocket? = null
        for (port in XsimContracts.WAKEUP_PORT_START until
            XsimContracts.WAKEUP_PORT_START + XsimContracts.WAKEUP_PORT_COUNT) {
            runCatching { ServerSocket(port, 50, InetAddress.getByName("127.0.0.1")) }.onSuccess {
                bound = it
                return@onSuccess
            }
            if (bound != null) break
        }
        server = bound ?: error("No wakeup port available")
        thread =
            Thread({
                while (running.get()) {
                    runCatching {
                        server.soTimeout = 1000
                        val client = server.accept()
                        client.use { socket ->
                            socket.soTimeout = 1000
                            val bytes = ByteArray(4)
                            var count = 0
                            while (count <
                                bytes.size
                            ) {
                                val read = socket.getInputStream().read(bytes, count, bytes.size - count)
                                if (read <
                                    0
                                ) {
                                    break
                                }
                                count += read
                            }
                            val now = System.currentTimeMillis()
                            if (count == 4 && bytes.toString(Charsets.US_ASCII) == XsimContracts.WAKEUP_MAGIC &&
                                now - lastWakeup >= minIntervalMs
                            ) {
                                lastWakeup = now
                                executor.execute(onWakeup)
                            }
                        }
                    }
                }
            }, "xsim-wakeup").apply {
                isDaemon = true
                start()
            }
    }

    override fun close() {
        running.set(false)
        server.close()
        thread.join(1500)
        executor.shutdownNow()
    }
}
