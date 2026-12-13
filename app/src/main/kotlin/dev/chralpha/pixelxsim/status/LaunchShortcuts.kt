package dev.chralpha.pixelxsim.status

import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.util.Consumer
import dev.chralpha.pixelxsim.MainActivity
import dev.chralpha.pixelxsim.ipc.DaemonConnectionState
import dev.chralpha.pixelxsim.ui.AppActions
import dev.chralpha.pixelxsim.ui.AppUiState

/** Launcher shortcuts declared in `res/xml/shortcuts.xml`. */
enum class LaunchShortcut(
    val action: String,
) {
    REPAIR("dev.chralpha.pixelxsim.action.REPAIR"),
    ACTIVITY("dev.chralpha.pixelxsim.action.ACTIVITY"),
    ;

    companion object {
        fun of(intent: Intent?): LaunchShortcut? = entries.firstOrNull { it.action == intent?.action }
    }
}

enum class RepairLaunch { WAIT, RUN, DROP }

/**
 * What a pending "Repair now" shortcut does in [state]: wait for the first connection and read, then repair once
 * when the daemon is usable with a confirmed SIM pair; otherwise the shortcut only opened the app.
 */
fun repairLaunch(state: AppUiState): RepairLaunch =
    when {
        state.initializing || state.connection == DaemonConnectionState.Connecting -> RepairLaunch.WAIT
        !state.usable -> RepairLaunch.DROP
        state.snapshot == null || state.busy -> RepairLaunch.WAIT
        state.pairConfirmed -> RepairLaunch.RUN
        else -> RepairLaunch.DROP
    }

/**
 * Routes launcher shortcuts from the launch intent and from new intents. A shortcut is handled once: it survives
 * recreation while pending, and recreating the activity does not replay the launch intent.
 */
@Composable
fun LaunchShortcutEffect(
    activity: ComponentActivity,
    state: AppUiState,
    actions: AppActions,
    openActivityTab: () -> Unit,
) {
    var pending by rememberSaveable { mutableStateOf(LaunchShortcut.of(activity.intent)) }
    DisposableEffect(activity) {
        val listener = Consumer<Intent> { intent -> LaunchShortcut.of(intent)?.let { pending = it } }
        activity.addOnNewIntentListener(listener)
        onDispose { activity.removeOnNewIntentListener(listener) }
    }
    LaunchedEffect(pending, state) {
        when (pending) {
            LaunchShortcut.ACTIVITY -> {
                pending = null
                openActivityTab()
            }
            LaunchShortcut.REPAIR ->
                when (repairLaunch(state)) {
                    RepairLaunch.WAIT -> Unit
                    RepairLaunch.DROP -> pending = null
                    RepairLaunch.RUN -> {
                        pending = null
                        actions.fixNow()
                    }
                }
            null -> Unit
        }
    }
}

/** Opens the app the way the launcher does, bringing an existing task forward instead of stacking a new screen. */
fun appLaunchIntent(context: Context): Intent =
    Intent(context, MainActivity::class.java)
        .setAction(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LAUNCHER)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
