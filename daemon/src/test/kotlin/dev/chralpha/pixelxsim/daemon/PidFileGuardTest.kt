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
        val guard =
            PidFileGuard.acquire(path, 52, {
                if (it ==
                    41
                ) {
                    "dev.chralpha.pixelxsim.daemon.XsimDaemon"
                } else {
                    "unrelated"
                }
            }, { pid, signal -> signals += pid to signal })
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
}
