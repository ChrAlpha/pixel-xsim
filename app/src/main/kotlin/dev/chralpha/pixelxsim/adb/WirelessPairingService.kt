package dev.chralpha.pixelxsim.adb

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.app.ServiceCompat
import dev.chralpha.pixelxsim.MainActivity
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.ui.PermissionPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

class WirelessPairingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var discovery: AdbMdnsDiscovery
    private lateinit var activator: WirelessAdbActivator
    private lateinit var controller: WirelessPairingController

    override fun onCreate() {
        super.onCreate()
        discovery = AdbMdnsDiscovery(this)
        activator = WirelessAdbActivator(this)
        createChannels()
        controller =
            WirelessPairingController(
                scope,
                object : WirelessPairingController.Host {
                    override fun promote(message: Int) = this@WirelessPairingService.promote(getString(message))

                    override fun showPairingPrompt(endpoint: ResolvedEndpoint) = showPairingNotification(endpoint)

                    override fun updateStatus(message: Int) {
                        notifySafely(FOREGROUND_NOTIFICATION_ID, notification(getString(message), CHANNEL_STATUS, true))
                    }

                    override fun stopForegroundAndPostResult(
                        message: Int?,
                        detail: String?,
                    ) {
                        ServiceCompat.stopForeground(this@WirelessPairingService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        if (message != null) {
                            val text =
                                when (message) {
                                    R.string.daemon_start_failed ->
                                        getString(
                                            message,
                                            detail ?: getString(R.string.connect_endpoint_not_found),
                                        )
                                    R.string.pairing_failed -> getString(message, detail)
                                    else -> getString(message)
                                }
                            notifySafely(RESULT_NOTIFICATION_ID, notification(text, CHANNEL_ALERT, false))
                        }
                    }

                    override fun cancelResult() {
                        NotificationManagerCompat.from(this@WirelessPairingService).cancel(RESULT_NOTIFICATION_ID)
                    }

                    override fun stopSelf() = this@WirelessPairingService.stopSelf()

                    override fun hasLocalNetworkPermission() = this@WirelessPairingService.hasLocalNetworkPermission()

                    override fun observePairing() = discovery.observe(AdbMdnsDiscovery.PAIRING_SERVICE)

                    override suspend fun discoverConnect() =
                        discovery.discover(AdbMdnsDiscovery.CONNECT_SERVICE, 15_000)

                    override suspend fun pair(
                        host: String,
                        port: Int,
                        code: String,
                    ) = activator.pair(host, port, code)

                    override suspend fun startDaemon(endpoint: ResolvedEndpoint) =
                        activator.startDaemon(endpoint.host, endpoint.port)
                },
            )
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (intent == null) return START_NOT_STICKY
        val rawCode =
            if (intent.action == ACTION_SUBMIT) {
                RemoteInput
                    .getResultsFromIntent(intent)
                    ?.getCharSequence(EXTRA_CODE)
                    ?.toString()
                    .orEmpty()
            } else {
                ""
            }
        controller.start(
            intent.action,
            intent.getStringExtra(EXTRA_HOST).orEmpty(),
            intent.getIntExtra(EXTRA_PORT, -1),
            rawCode,
        )
        return START_NOT_STICKY
    }

    private fun hasLocalNetworkPermission(): Boolean =
        PermissionPolicy.hasLocalNetworkPermission(Build.VERSION.SDK_INT) {
            checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }

    private fun promote(message: String) {
        val notification = notification(message, CHANNEL_STATUS, true)
        try {
            ServiceCompat.startForeground(
                this,
                FOREGROUND_NOTIFICATION_ID,
                notification,
                if (Build.VERSION.SDK_INT >= 34) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                } else {
                    0
                },
            )
        } catch (_: ForegroundServiceStartNotAllowedException) {
            notifySafely(FOREGROUND_NOTIFICATION_ID, notification)
        }
    }

    private fun showPairingNotification(endpoint: ResolvedEndpoint) {
        val replyIntent =
            Intent(this, WirelessPairingService::class.java).apply {
                action = ACTION_SUBMIT
                putExtra(EXTRA_HOST, endpoint.host)
                putExtra(EXTRA_PORT, endpoint.port)
            }
        val pending =
            PendingIntent.getForegroundService(
                this,
                2,
                replyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
        val input = RemoteInput.Builder(EXTRA_CODE).setLabel(getString(R.string.pairing_code)).build()
        val reply =
            NotificationCompat.Action
                .Builder(0, getString(R.string.submit_code), pending)
                .addRemoteInput(input)
                .build()
        val message = getString(R.string.pairing_endpoint_found, endpoint.host, endpoint.port)
        notifySafely(
            FOREGROUND_NOTIFICATION_ID,
            notificationBuilder(message, CHANNEL_ALERT, true).addAction(reply).addAction(cancelAction()).build(),
        )
    }

    private fun notifySafely(
        id: Int,
        notification: Notification,
    ) {
        if (PermissionPolicy.hasNotificationPermission(Build.VERSION.SDK_INT) {
                checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
            }
        ) {
            NotificationManagerCompat.from(this).notify(id, notification)
        }
    }

    private fun notification(
        message: String,
        channel: String,
        ongoing: Boolean,
    ): Notification =
        notificationBuilder(message, channel, ongoing)
            .apply {
                if (ongoing) addAction(cancelAction())
            }.build()

    private fun notificationBuilder(
        message: String,
        channel: String,
        ongoing: Boolean,
    ): NotificationCompat.Builder =
        NotificationCompat
            .Builder(this, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(
                if (channel ==
                    CHANNEL_ALERT
                ) {
                    NotificationCompat.PRIORITY_HIGH
                } else {
                    NotificationCompat.PRIORITY_LOW
                },
            ).setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    1,
                    Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )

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

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        obsoleteChannels.forEach(nm::deleteNotificationChannel)
        channelSpecs.forEach { spec ->
            nm.createNotificationChannel(
                NotificationChannel(spec.id, getString(spec.name), spec.importance).apply {
                    if (spec.silent) setSound(null, null)
                    if (spec.id == CHANNEL_ALERT) {
                        setShowBadge(false)
                        setAllowBubbles(false)
                    }
                },
            )
        }
    }

    override fun onTimeout(startId: Int) = controller.onTimeout()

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
        internal const val LEGACY_CHANNEL_ID = "wireless_pairing"
        internal const val CHANNEL_STATUS = "wireless_pairing_status"
        internal const val CHANNEL_ALERT = "wireless_pairing_alert"
        internal const val FOREGROUND_NOTIFICATION_ID = 41
        internal const val RESULT_NOTIFICATION_ID = 42

        internal val obsoleteChannels = listOf(LEGACY_CHANNEL_ID)
        internal val channelSpecs =
            listOf(
                ChannelSpec(
                    CHANNEL_STATUS,
                    R.string.pairing_channel,
                    NotificationManager.IMPORTANCE_LOW,
                    silent = false,
                ),
                ChannelSpec(
                    CHANNEL_ALERT,
                    R.string.pairing_alert_channel,
                    NotificationManager.IMPORTANCE_HIGH,
                    silent = true,
                ),
            )

        internal fun sanitizePairingCode(rawCode: String): String = rawCode.filterNot(Char::isWhitespace)
    }
}

internal data class ChannelSpec(
    val id: String,
    val name: Int,
    val importance: Int,
    val silent: Boolean,
)
