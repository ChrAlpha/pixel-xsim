package dev.chralpha.pixelxsim.ui.shell

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.net.toUri

/** System integrations screens can trigger. Provided by the activity; a no-op instance serves previews and tests. */
@Stable
class PlatformActions(
    /** Developer options with the Wireless debugging row highlighted. */
    val openWirelessDebugging: () -> Unit,
    /** Network & internet, where the default data SIM is chosen. */
    val openNetworkSettings: () -> Unit,
    /** The mobile network page of one SIM (backup calling, Wi-Fi calling live there). */
    val openSimSettings: (subId: Int) -> Unit,
    val openNotificationSettings: () -> Unit,
    val openLanguageSettings: () -> Unit,
    /** Requests missing runtime permissions; [onGranted] runs when all are granted. */
    val requestPermissions: (onGranted: () -> Unit) -> Unit,
    /** Requests permissions if needed, starts the pairing notification service and opens Wireless debugging. */
    val startPairing: () -> Unit,
    val copy: (label: String, text: String) -> Unit,
    val share: (subject: String, text: String) -> Unit,
) {
    companion object {
        val NoOp = PlatformActions({}, {}, {}, {}, {}, {}, {}, { _, _ -> }, { _, _ -> })

        /** Settings highlights the preference with this key when it opens. */
        private const val EXTRA_HIGHLIGHT = ":settings:fragment_args_key"
        private const val WIRELESS_DEBUGGING_KEY = "toggle_adb_wireless"

        fun create(
            context: Context,
            requestPermissions: (onGranted: () -> Unit) -> Unit,
            startPairingService: () -> Unit,
        ): PlatformActions {
            fun launch(vararg intents: Intent) {
                for (intent in intents) {
                    try {
                        context.startActivity(intent)
                        return
                    } catch (_: ActivityNotFoundException) {
                        continue
                    }
                }
            }
            val wirelessDebugging = {
                launch(
                    Intent(
                        Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS,
                    ).putExtra(EXTRA_HIGHLIGHT, WIRELESS_DEBUGGING_KEY),
                )
            }
            return PlatformActions(
                openWirelessDebugging = wirelessDebugging,
                openNetworkSettings = { launch(Intent(Settings.ACTION_WIRELESS_SETTINGS)) },
                openSimSettings = { subId ->
                    launch(
                        Intent(Settings.ACTION_NETWORK_OPERATOR_SETTINGS).putExtra(Settings.EXTRA_SUB_ID, subId),
                        Intent(Settings.ACTION_WIRELESS_SETTINGS),
                    )
                },
                openNotificationSettings = {
                    launch(
                        Intent(
                            Settings.ACTION_APP_NOTIFICATION_SETTINGS,
                        ).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                    )
                },
                openLanguageSettings = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        launch(Intent(Settings.ACTION_APP_LOCALE_SETTINGS, "package:${context.packageName}".toUri()))
                    } else {
                        launch(Intent(Settings.ACTION_LOCALE_SETTINGS))
                    }
                },
                requestPermissions = requestPermissions,
                startPairing = {
                    requestPermissions {
                        startPairingService()
                        wirelessDebugging()
                    }
                },
                copy = { label, text ->
                    context
                        .getSystemService(
                            ClipboardManager::class.java,
                        ).setPrimaryClip(ClipData.newPlainText(label, text))
                },
                share = { subject, text ->
                    val send =
                        Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, subject)
                            .putExtra(Intent.EXTRA_TEXT, text)
                    launch(Intent.createChooser(send, subject))
                },
            )
        }
    }
}

val LocalPlatformActions = staticCompositionLocalOf { PlatformActions.NoOp }
