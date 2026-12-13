package dev.chralpha.pixelxsim.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class FileControlStoreTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun committedStateSurvivesRestartAndInterruptedReplacement() {
        val store = FileControlStore(folder.root)
        assertNull(store.load())
        store.save("disabled")
        store.save("enabled")
        folder.newFile("control.tmp").writeText("unfinished")
        assertEquals("enabled", FileControlStore(folder.root).load())
    }

    @Test fun failedWriteKeepsPreviousStateAndReportsFailure() {
        val store = FileControlStore(folder.root)
        store.save("disabled")
        folder.newFolder("control.tmp")
        assertThrows(IOException::class.java) { store.save("enabled") }
        assertEquals("disabled", store.load())
    }

    @Test fun readErrorsPropagateInsteadOfReturningFreshState() {
        folder.newFolder("control.json")
        assertThrows(IOException::class.java) { FileControlStore(folder.root).load() }
    }
}
