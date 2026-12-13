package dev.chralpha.pixelxsim.daemon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class PidFileGuardTest {
    @Test fun terminatesDaemonAndProtectsReusedPidThenReleasesOwnedFile() {
        val path = Files.createTempDirectory("pidguard").resolve("daemon.pid").toString()
        Files.writeString(
            java.nio.file.Path
                .of(path),
            "41",
        )
        val signals = mutableListOf<Pair<Int, Int>>()
        var alive = true
        val guard =
            PidFileGuard.acquire(path, 52, {
                if (alive && it ==
                    41
                ) {
                    "dev.chralpha.pixelxsim.daemon.XsimDaemon"
                } else {
                    "unrelated"
                }
            }, { pid, signal ->
                signals += pid to signal
                alive = false
            })
        assertEquals(listOf(41 to 15), signals)
        assertEquals(
            "52",
            Files.readString(
                java.nio.file.Path
                    .of(path),
            ),
        )
        guard.release()
        assertFalse(
            Files.exists(
                java.nio.file.Path
                    .of(path),
            ),
        )
    }

    @Test fun doesNotSignalUnrelatedPid() {
        val path = Files.createTempDirectory("pidguard").resolve("daemon.pid").toString()
        Files.writeString(
            java.nio.file.Path
                .of(path),
            "41",
        )
        var signaled = false
        PidFileGuard.acquire(path, 52, { "other process" }, { _, _ -> signaled = true }).release()
        assertFalse(signaled)
        assertTrue(
            Files
                .exists(
                    java.nio.file.Path
                        .of(path),
                ).not(),
        )
    }

    @Test fun waitsForSlowGracefulExit() {
        val path = Files.createTempDirectory("pidguard").resolve("daemon.pid")
        Files.writeString(path, "41")
        var reads = 0
        val signals = mutableListOf<Int>()
        val guard =
            PidFileGuard.acquire(path.toString(), 52, {
                if (reads++ < 5) "XsimDaemon" else null
            }, { _, signal -> signals += signal })
        assertEquals(listOf(15), signals)
        assertEquals("52", Files.readString(path))
        guard.release()
    }

    @Test fun escalatesToSigkillBeforePublishingNewPid() {
        val path = Files.createTempDirectory("pidguard").resolve("daemon.pid")
        Files.writeString(path, "41")
        var alive = true
        val signals = mutableListOf<Int>()
        val guard =
            PidFileGuard.acquire(path.toString(), 52, {
                if (alive) "XsimDaemon" else null
            }, { _, signal ->
                assertEquals("41", Files.readString(path))
                signals += signal
                if (signal == 9) alive = false
            })
        assertEquals(listOf(15, 9), signals)
        assertEquals("52", Files.readString(path))
        guard.release()
    }

    @Test fun refusesToOverwritePidWhenOldDaemonSurvivesSigkill() {
        val path = Files.createTempDirectory("pidguard").resolve("daemon.pid")
        Files.writeString(path, "41")
        val signals = mutableListOf<Int>()
        val failure =
            org.junit.Assert.assertThrows(IllegalStateException::class.java) {
                PidFileGuard.acquire(path.toString(), 52, { "XsimDaemon" }, { _, signal -> signals += signal })
            }
        assertEquals("Previous XsimDaemon process 41 failed to exit", failure.message)
        assertEquals(listOf(15, 9), signals)
        assertEquals("41", Files.readString(path))
    }
}
