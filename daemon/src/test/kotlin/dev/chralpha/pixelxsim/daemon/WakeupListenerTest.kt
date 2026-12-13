package dev.chralpha.pixelxsim.daemon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class WakeupListenerTest {
    private fun send(
        port: Int,
        payload: String,
    ) {
        Socket(InetAddress.getByName("127.0.0.1"), port).use { it.getOutputStream().write(payload.toByteArray()) }
    }

    @Test fun validatesPayloadRateLimitsAndFallsBack() {
        val blocker = ServerSocket(XsimContracts.WAKEUP_PORT_START, 50, InetAddress.getByName("127.0.0.1"))
        val called = CountDownLatch(1)
        val total =
            java.util.concurrent.atomic
                .AtomicInteger()
        val listener =
            WakeupListener({
                total.incrementAndGet()
                called.countDown()
            }, 1500)
        try {
            assertTrue(listener.port != XsimContracts.WAKEUP_PORT_START)
            send(listener.port, "BAD!")
            send(listener.port, "XSIM")
            assertTrue(called.await(2, TimeUnit.SECONDS))
            send(listener.port, "XSIM")
            Thread.sleep(200)
            assertEquals(1, total.get())
        } finally {
            listener.close()
            blocker.close()
        }
    }
}
