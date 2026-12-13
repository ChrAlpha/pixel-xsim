package dev.chralpha.pixelxsim.adb

import android.content.Context
import androidx.core.content.edit
import dev.chralpha.pixelxsim.core.adb.AdbPairingClient
import dev.chralpha.pixelxsim.core.adb.AdbStreamClient
import dev.chralpha.pixelxsim.core.crypto.AndroidPubkey
import dev.chralpha.pixelxsim.daemon.XsimContracts
import dev.chralpha.pixelxsim.ipc.DaemonConnectionHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

class WirelessAdbActivator(
    private val context: Context,
) {
    private val keyStore = AndroidAdbKeyStore(context)
    private val preferences = context.getSharedPreferences("xsim_adb_keys", Context.MODE_PRIVATE)

    suspend fun pair(
        host: String,
        port: Int,
        pairingCode: String,
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(isLocalDeviceHost(host)) { "Wireless ADB endpoint must be on this device" }
                require(pairingCode.matches(Regex("\\d{6}"))) { "Pairing code must contain 6 digits" }
                val keys = keyStore.loadOrCreate()
                AdbPairingClient(
                    host,
                    port,
                    pairingCode,
                    keyStore.createSslContext(keys),
                    keys.publicKeyBytes,
                ) { socket, label, length ->
                    TlsKeyExporter.export(socket, label, length)
                }.pair()
                preferences.edit { putBoolean("paired", true) }
            }
        }

    suspend fun startDaemon(
        host: String,
        port: Int,
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val keys = keyStore.loadOrCreate()
                require(isLocalDeviceHost(host)) { "Wireless ADB endpoint must be on this device" }
                val packageName = context.packageName
                val userId = android.os.Process.myUid() / 100_000
                val versionCode =
                    context.packageManager
                        .getPackageInfo(packageName, 0)
                        .longVersionCode
                        .toInt()
                val client =
                    AdbStreamClient(
                        host,
                        port,
                        keyStore.createSslContext(keys),
                        keys.publicKeyBytes,
                        { token -> AndroidPubkey.signToken(keys.privateKey, token) },
                    )
                val result =
                    client.use {
                        it.connect()
                        it.execShell(WirelessCommandBuilder.buildDaemonLaunchScript(packageName, userId, versionCode))
                    }
                check("OK:LAUNCHED" in result) { result.ifBlank { "Daemon launch failed" } }
                DaemonConnectionHolder.probeRunningDaemon()
                check(DaemonConnectionHolder.awaitConnected()) { "Daemon launched, but Binder did not connect" }
            }
        }

    companion object {
        fun isLocalDeviceHost(host: String): Boolean =
            runCatching {
                val addresses = java.net.InetAddress.getAllByName(host)
                val local =
                    java.net.NetworkInterface
                        .getNetworkInterfaces()
                        ?.toList()
                        .orEmpty()
                        .flatMap { it.inetAddresses.toList() }
                addresses.isNotEmpty() &&
                    addresses.all { address ->
                        address.isLoopbackAddress || local.any { it.address.contentEquals(address.address) }
                    }
            }.getOrDefault(false)

        fun isEndpointReachable(
            host: String,
            port: Int,
        ): Boolean =
            runCatching {
                Socket().use { it.connect(InetSocketAddress(host, port), 500) }
                true
            }.getOrDefault(false)
    }
}
