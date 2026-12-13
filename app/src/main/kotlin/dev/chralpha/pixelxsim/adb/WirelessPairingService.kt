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
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class WirelessPairingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var discovery: AdbMdnsDiscovery
    private lateinit var activator: WirelessAdbActivator
    private var discoveryJob: Job? = null
    private var submitJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        discovery = AdbMdnsDiscovery(this)
        activator = WirelessAdbActivator(this)
        createChannels()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (intent == null) return START_NOT_STICKY
        when (intent.action) {
            ACTION_CANCEL -> {
                discoveryJob?.cancel()
                submitJob?.cancel()
                NotificationManagerCompat.from(this).cancel(RESULT_NOTIFICATION_ID)
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            ACTION_SUBMIT -> {
                promote(getString(R.string.pairing_in_progress))
                if (submitJob?.isActive == true) return START_NOT_STICKY
                discoveryJob?.cancel()
                val rawCode =
                    RemoteInput
                        .getResultsFromIntent(
                            intent,
                        )?.getCharSequence(EXTRA_CODE)
                        ?.toString()
                        .orEmpty()
                val code = sanitizePairingCode(rawCode)
                val host = intent.getStringExtra(EXTRA_HOST).orEmpty()
                val port = intent.getIntExtra(EXTRA_PORT, -1)
                submitJob =
                    scope.launch {
                        val result = activator.pair(host, port, code)
                        if (result.isSuccess) {
                            notifySafely(
                                FOREGROUND_NOTIFICATION_ID,
                                notification(getString(R.string.pairing_complete), CHANNEL_STATUS, true),
                            )
                            val endpoint = discovery.discover(AdbMdnsDiscovery.CONNECT_SERVICE, 15_000)
                            val launch = endpoint?.let { activator.startDaemon(it.host, it.port) }
                            finish(
                                if (launch?.isSuccess == true) {
                                    getString(R.string.daemon_started)
                                } else {
                                    getString(
                                        R.string.daemon_start_failed,
                                        launch?.exceptionOrNull()?.message
                                            ?: getString(R.string.connect_endpoint_not_found),
                                    )
                                },
                            )
                        } else {
                            finish(getString(R.string.pairing_failed, result.exceptionOrNull()?.message))
                        }
                    }
            }
            else -> {
                NotificationManagerCompat.from(this).cancel(RESULT_NOTIFICATION_ID)
                discoveryJob?.cancel()
                if (submitJob?.isActive == true) {
                    promote(getString(R.string.pairing_in_progress))
                    return START_NOT_STICKY
                }
                promote(getString(R.string.waiting_for_pairing_code))
                if (!hasLocalNetworkPermission()) {
                    finish(getString(R.string.pairing_permission_required))
                    return START_NOT_STICKY
                }
                discoveryJob =
                    scope.launch {
                        var lastPromptedEndpoint: ResolvedEndpoint? = null
                        discovery.observe(AdbMdnsDiscovery.PAIRING_SERVICE).collect { event ->
                            when (event) {
                                is DiscoveryEvent.Endpoint -> {
                                    val endpoint = event.endpoint
                                    if (endpoint != null && endpoint != lastPromptedEndpoint) {
                                        lastPromptedEndpoint = endpoint
                                        showPairingNotification(endpoint)
                                    } else if (endpoint == null && lastPromptedEndpoint != null) {
                                        lastPromptedEndpoint = null
                                        notifySafely(
                                            FOREGROUND_NOTIFICATION_ID,
                                            notification(
                                                getString(R.string.waiting_for_pairing_code),
                                                CHANNEL_STATUS,
                                                true,
                                            ),
                                        )
                                    }
                                }
                                DiscoveryEvent.PermissionDenied ->
                                    finish(
                                        getString(R.string.pairing_permission_required),
                                    )
                                is DiscoveryEvent.Failed -> finish(getString(R.string.pairing_endpoint_not_found))
                            }
                        }
                    }
            }
        }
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

    private fun finish(message: String) {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        notifySafely(RESULT_NOTIFICATION_ID, notification(message, CHANNEL_ALERT, false))
        stopSelf()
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
        nm.deleteNotificationChannel(LEGACY_CHANNEL_ID)
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_STATUS,
                getString(R.string.pairing_channel),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ALERT,
                getString(R.string.pairing_alert_channel),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                setSound(null, null)
                setShowBadge(false)
                setAllowBubbles(false)
            },
        )
    }

    override fun onTimeout(startId: Int) {
        discoveryJob?.cancel()
        submitJob?.cancel()
        finish(getString(R.string.pairing_endpoint_not_found))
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
        internal const val LEGACY_CHANNEL_ID = "wireless_pairing"
        internal const val CHANNEL_STATUS = "wireless_pairing_status"
        internal const val CHANNEL_ALERT = "wireless_pairing_alert"
        internal const val FOREGROUND_NOTIFICATION_ID = 41
        internal const val RESULT_NOTIFICATION_ID = 42

        internal fun sanitizePairingCode(rawCode: String): String = rawCode.filterNot(Char::isWhitespace)
    }
}
