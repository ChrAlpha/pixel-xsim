package dev.chralpha.pixelxsim.adb

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import dev.chralpha.pixelxsim.MainActivity
import dev.chralpha.pixelxsim.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class WirelessPairingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var discovery: AdbMdnsDiscovery
    private lateinit var activator: WirelessAdbActivator

    override fun onCreate() {
        super.onCreate()
        discovery = AdbMdnsDiscovery(this)
        activator = WirelessAdbActivator(this)
        createChannel()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (intent == null) return START_NOT_STICKY
        if (intent.action == ACTION_CANCEL) {
            stopSelf()
            return START_NOT_STICKY
        }
        val code = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(EXTRA_CODE)?.toString()
        val host = intent.getStringExtra(EXTRA_HOST)
        val port = intent.getIntExtra(EXTRA_PORT, -1)
        if (code != null && host != null && port > 0) {
            showNotification(getString(R.string.pairing_in_progress), ongoing = true)
            scope.launch {
                val result = activator.pair(host, port, code)
                if (result.isSuccess) {
                    showNotification(getString(R.string.pairing_complete), ongoing = true)
                    val endpoint = discovery.discover(AdbMdnsDiscovery.CONNECT_SERVICE, 15_000)
                    val launch = endpoint?.let { activator.startDaemon(it.host, it.port) }
                    showNotification(
                        if (launch?.isSuccess == true) {
                            getString(R.string.daemon_started)
                        } else {
                            getString(
                                R.string.daemon_start_failed,
                                launch?.exceptionOrNull()?.message ?: getString(R.string.connect_endpoint_not_found),
                            )
                        },
                        ongoing = false,
                    )
                    stopSelf()
                } else {
                    showNotification(
                        getString(R.string.pairing_failed, result.exceptionOrNull()?.message),
                        ongoing = false,
                    )
                    stopSelf()
                }
            }
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, notification(getString(R.string.waiting_for_pairing_code), ongoing = true))
        scope.launch {
            val endpoint = discovery.discover(AdbMdnsDiscovery.PAIRING_SERVICE, 60_000)
            if (endpoint != null) {
                showPairingNotification(endpoint)
            } else {
                showNotification(getString(R.string.pairing_endpoint_not_found), ongoing = false)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun showPairingNotification(endpoint: ResolvedEndpoint) {
        val replyIntent =
            Intent(this, WirelessPairingService::class.java).apply {
                action = ACTION_SUBMIT
                putExtra(EXTRA_HOST, endpoint.host)
                putExtra(EXTRA_PORT, endpoint.port)
            }
        val pending =
            PendingIntent.getService(
                this,
                2,
                replyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
        val input = RemoteInput.Builder(EXTRA_CODE).setLabel(getString(R.string.pairing_code)).build()
        val reply =
            NotificationCompat.Action
                .Builder(
                    0,
                    getString(R.string.submit_code),
                    pending,
                ).addRemoteInput(input)
                .build()
        val notification =
            notification(
                getString(R.string.pairing_endpoint_found, endpoint.host, endpoint.port),
                ongoing = true,
            ).let {
                NotificationCompat
                    .Builder(this, CHANNEL_ID)
                    .also { builder ->
                        builder
                            .setSmallIcon(R.drawable.ic_notification)
                            .setContentTitle(getString(R.string.app_name))
                            .setContentText(getString(R.string.pairing_endpoint_found, endpoint.host, endpoint.port))
                            .setOngoing(true)
                            .addAction(reply)
                            .addAction(cancelAction())
                    }.build()
            }
        notifySafely(notification)
    }

    private fun showNotification(
        message: String,
        ongoing: Boolean,
    ) {
        notifySafely(notification(message, ongoing))
    }

    private fun notifySafely(notification: Notification) {
        if (Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED
        ) {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification)
        }
    }

    private fun notification(
        message: String,
        ongoing: Boolean,
    ): Notification =
        NotificationCompat
            .Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(message)
            .setOngoing(ongoing)
            .addAction(cancelAction())
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    1,
                    Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            ).build()

    private fun cancelAction(): NotificationCompat.Action =
        NotificationCompat.Action
            .Builder(
                0,
                getString(R.string.cancel),
                PendingIntent.getService(
                    this,
                    3,
                    Intent(this, WirelessPairingService::class.java).setAction(ACTION_CANCEL),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            ).build()

    private fun createChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.pairing_channel),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
    }

    override fun onDestroy() {
        scope.cancel()
        discovery.close()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_CANCEL = "dev.chralpha.pixelxsim.action.CANCEL_PAIRING"
        const val ACTION_SUBMIT = "dev.chralpha.pixelxsim.action.SUBMIT_PAIRING"
        const val EXTRA_HOST = "host"
        const val EXTRA_PORT = "port"
        const val EXTRA_CODE = "pairing_code"
        private const val CHANNEL_ID = "wireless_pairing"
        private const val NOTIFICATION_ID = 41
    }
}
