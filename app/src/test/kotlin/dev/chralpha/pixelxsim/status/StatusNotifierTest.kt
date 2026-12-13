package dev.chralpha.pixelxsim.status

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import dev.chralpha.pixelxsim.core.model.ImsTech
import dev.chralpha.pixelxsim.core.model.StatusAlert
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StatusNotifierTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val notifications = app.getSystemService(NotificationManager::class.java)

    private fun alert(
        kind: StatusAlert.Kind,
        tech: ImsTech,
    ) = StatusAlert(kind, 2, "Home Mobile", 1_765_600_000_000L, tech.code)

    @Test fun messagesNameTheSimAndHowCallsReachIt() {
        val resources = app.resources
        assertEquals(
            AlertMessage(
                "Backup calling stopped for Home Mobile",
                "IMS is not registered, so calls to this SIM may not arrive.",
            ),
            alertMessage(resources, alert(StatusAlert.Kind.DEGRADED, ImsTech.UNKNOWN)),
        )
        assertEquals(
            AlertMessage(
                "Backup calling stopped for Home Mobile",
                "Registered for Backup calling, but the carrier tunnel is down, so calls may not arrive.",
            ),
            alertMessage(resources, alert(StatusAlert.Kind.DEGRADED, ImsTech.CROSS_SIM)),
        )
        assertEquals(
            AlertMessage("Backup calling is back", "Home Mobile receives calls again over Wi-Fi calling."),
            alertMessage(resources, alert(StatusAlert.Kind.RECOVERED, ImsTech.WIFI)),
        )
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun messagesAreLocalized() {
        assertEquals(
            AlertMessage("备援通话已恢复", "Home Mobile 已可再次通过备援通话接听来电。"),
            alertMessage(app.resources, alert(StatusAlert.Kind.RECOVERED, ImsTech.CROSS_SIM)),
        )
    }

    @Test fun recoveryQuietlyReplacesTheDegradedAlert() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        StatusNotifier.post(app, alert(StatusAlert.Kind.DEGRADED, ImsTech.UNKNOWN))
        val degraded = shadowOf(notifications).allNotifications.single()
        val channel = notifications.getNotificationChannel(degraded.channelId)
        assertEquals("Backup calling alerts", channel.name)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
        assertEquals(
            "Backup calling stopped for Home Mobile",
            degraded.extras.getString(Notification.EXTRA_TITLE),
        )
        assertTrue(degraded.contentIntent != null)

        StatusNotifier.post(app, alert(StatusAlert.Kind.RECOVERED, ImsTech.CROSS_SIM))
        val recovered = shadowOf(notifications).allNotifications.single()
        assertEquals("Backup calling is back", recovered.extras.getString(Notification.EXTRA_TITLE))
        assertTrue(recovered.flags and Notification.FLAG_AUTO_CANCEL != 0)
        assertEquals(Notification.GROUP_ALERT_SUMMARY, recovered.groupAlertBehavior)
    }

    @Test fun withoutNotificationPermissionNothingIsPosted() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        StatusNotifier.post(app, alert(StatusAlert.Kind.DEGRADED, ImsTech.UNKNOWN))
        assertTrue(shadowOf(notifications).allNotifications.isEmpty())
    }
}
