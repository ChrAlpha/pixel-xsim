package dev.chralpha.pixelxsim.ipc

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import dev.chralpha.pixelxsim.core.model.StatusJsonCodec
import dev.chralpha.pixelxsim.daemon.ControlStore
import dev.chralpha.pixelxsim.daemon.XsimContracts
import dev.chralpha.pixelxsim.status.StatusNotifier
import java.io.File
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

class XsimBinderProvider : ContentProvider() {
    private val controls by lazy { FileControlStore(requireContext().noBackupFilesDir) }

    override fun call(
        method: String,
        arg: String?,
        extras: Bundle?,
    ): Bundle {
        val callerUid = Binder.getCallingUid()
        if (callerUid != Process.SHELL_UID && callerUid != 0) throw SecurityException("Unauthorized caller UID")
        if (method == XsimContracts.BINDER_METHOD_CONTROL) {
            if (arg != null) controls.save(arg)
            return Bundle().apply { putString(XsimContracts.EXTRA_CONTROL_STATE, controls.load()) }
        }
        if (method == XsimContracts.BINDER_METHOD_ALERT) {
            StatusNotifier.post(requireContext(), StatusJsonCodec.decodeAlert(requireNotNull(arg) { "Missing alert" }))
            return Bundle()
        }
        if (method != XsimContracts.BINDER_METHOD_DELIVER) return Bundle()
        val binder =
            extras?.getBinder(XsimContracts.EXTRA_DAEMON_BINDER)
                ?: throw IllegalArgumentException("Missing daemon Binder")
        DaemonConnectionHolder.onBinderDelivered(binder)
        return Bundle().apply { putBinder(XsimContracts.EXTRA_CLIENT_TOKEN_BINDER, DaemonConnectionHolder.clientToken) }
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(
        uri: Uri,
        values: ContentValues?,
    ): Uri? = null

    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}

internal class FileControlStore(
    directory: File,
) : ControlStore {
    private val state = directory.resolve("control.json").toPath()
    private val pending = directory.resolve("control.tmp").toPath()

    override fun load(): String? =
        try {
            Files.readAllBytes(state).decodeToString(throwOnInvalidSequence = true)
        } catch (_: NoSuchFileException) {
            null
        }

    @Synchronized
    override fun save(value: String) {
        Files.write(
            pending,
            value.encodeToByteArray(),
            StandardOpenOption.CREATE,
            StandardOpenOption.TRUNCATE_EXISTING,
            StandardOpenOption.WRITE,
            StandardOpenOption.SYNC,
        )
        Files.move(pending, state, StandardCopyOption.ATOMIC_MOVE)
    }
}
