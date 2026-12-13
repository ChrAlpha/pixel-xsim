package dev.chralpha.pixelxsim.status

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.core.model.ImsTech
import dev.chralpha.pixelxsim.core.model.StatusAlert
import dev.chralpha.pixelxsim.ui.PermissionPolicy
import dev.chralpha.pixelxsim.ui.labelRes

data class AlertMessage(
    val title: String,
    val text: String,
)

/** Notification text for [alert]: which SIM stopped and why, or that backup calling is back and over what. */
fun alertMessage(
    resources: Resources,
    alert: StatusAlert,
): AlertMessage {
    val tech = ImsTech.fromCode(alert.imsTech)
    return when (alert.kind) {
        StatusAlert.Kind.DEGRADED ->
            AlertMessage(
                resources.getString(R.string.surface_alert_degraded_title, alert.simName),
                if (tech == ImsTech.WIFI || tech == ImsTech.CROSS_SIM) {
                    resources.getString(R.string.surface_alert_degraded_tunnel, resources.getString(tech.labelRes()))
                } else {
                    resources.getString(R.string.problem_ims_unregistered_hint)
                },
            )
        StatusAlert.Kind.RECOVERED ->
            AlertMessage(
                resources.getString(R.string.surface_alert_recovered_title),
                resources.getString(
                    R.string.surface_alert_recovered_text,
                    alert.simName,
                    resources.getString(tech.labelRes()),
                ),
            )
    }
}

/**
 * Posts the daemon's backup-calling alerts as one notification: a degradation alerts, and the recovery replaces it
 * quietly. Without notification permission the alert is dropped.
 */
object StatusNotifier {
    private const val CHANNEL_ID = "backup_calling_alerts"

    /** Distinct from the Wireless Debugging pairing notifications (41, 42). */
    private const val NOTIFICATION_ID = 43

    fun post(
        context: Context,
        alert: StatusAlert,
    ) {
        val granted =
            PermissionPolicy.hasNotificationPermission(Build.VERSION.SDK_INT) {
                context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
            }
        if (!granted) return
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.surface_alert_channel),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { description = context.getString(R.string.surface_alert_channel_description) },
        )
        val message = alertMessage(context.resources, alert)
        val notification =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(message.title)
                .setContentText(message.text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message.text))
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setWhen(alert.atMs)
                .setShowWhen(true)
                .setSilent(alert.kind == StatusAlert.Kind.RECOVERED)
                .setAutoCancel(true)
                .setContentIntent(
                    PendingIntent.getActivity(context, 0, appLaunchIntent(context), PendingIntent.FLAG_IMMUTABLE),
                ).build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
    }
}
