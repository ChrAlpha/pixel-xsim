package dev.chralpha.pixelxsim.daemon

import java.io.File

class PidFileGuard private constructor(
    private val file: File,
    private val currentPid: Int,
) {
    fun release() {
        if (file
                .takeIf { it.exists() }
                ?.readText()
                ?.trim()
                ?.toIntOrNull() == currentPid
        ) {
            file.delete()
        }
    }

    companion object {
        fun acquire(
            pidFilePath: String,
            currentPid: Int,
            procCmdlineReader: (Int) -> String?,
            signalSender: (Int, Int) -> Unit,
        ): PidFileGuard {
            val file = File(pidFilePath)
            val previous = runCatching { file.readText().trim().toInt() }.getOrNull()
            if (previous != null && previous != currentPid &&
                procCmdlineReader(previous)?.contains("XsimDaemon") == true
            ) {
                runCatching { signalSender(previous, 15) }
                val deadline = System.nanoTime() + 2_000_000_000L
                while (System.nanoTime() < deadline &&
                    procCmdlineReader(previous)?.contains("XsimDaemon") == true
                ) {
                    Thread.sleep(50)
                }
            }
            if (previous != null && previous != currentPid &&
                procCmdlineReader(previous)?.contains("XsimDaemon") == true
            ) {
                runCatching { signalSender(previous, 9) }
                val deadline = System.nanoTime() + 1_000_000_000L
                while (System.nanoTime() < deadline &&
                    procCmdlineReader(previous)?.contains("XsimDaemon") == true
                ) {
                    Thread.sleep(50)
                }
                check(procCmdlineReader(previous)?.contains("XsimDaemon") != true) {
                    "Previous XsimDaemon process $previous failed to exit"
                }
            }
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, "${file.name}.$currentPid.tmp")
            temp.writeText(currentPid.toString())
            check(temp.renameTo(file)) { "Unable to publish daemon pid file" }
            return PidFileGuard(file, currentPid)
        }
    }
}
