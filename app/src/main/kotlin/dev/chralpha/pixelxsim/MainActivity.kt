package dev.chralpha.pixelxsim

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.rememberNavBackStack
import dev.chralpha.pixelxsim.status.LaunchShortcutEffect
import dev.chralpha.pixelxsim.ui.AppViewModel
import dev.chralpha.pixelxsim.ui.PermissionPolicy
import dev.chralpha.pixelxsim.ui.shell.AppShell
import dev.chralpha.pixelxsim.ui.shell.BackStackNavigator
import dev.chralpha.pixelxsim.ui.shell.LocalPlatformActions
import dev.chralpha.pixelxsim.ui.shell.OverviewRoute
import dev.chralpha.pixelxsim.ui.shell.PlatformActions
import dev.chralpha.pixelxsim.ui.shell.Tab
import dev.chralpha.pixelxsim.ui.theme.XsimTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { XsimTheme { PixelXsimApp() } }
    }
}

@Composable
private fun PixelXsimApp(viewModel: AppViewModel = viewModel()) {
    val context = LocalContext.current
    val activity = context as ComponentActivity
    val state by viewModel.state.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun syncPermissions() {
        viewModel.updatePermissions(
            PermissionPolicy.hasLocalNetworkPermission(Build.VERSION.SDK_INT, ::isGranted),
            PermissionPolicy.hasNotificationPermission(Build.VERSION.SDK_INT, ::isGranted),
        )
    }

    val pendingGrant = remember { arrayOfNulls<() -> Unit>(1) }
    val permissions =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            syncPermissions()
            val missing = PermissionPolicy.missingPermissions(Build.VERSION.SDK_INT, ::isGranted)
            val onGranted = pendingGrant[0]
            pendingGrant[0] = null
            if (missing.isEmpty()) {
                onGranted?.invoke()
            } else if (missing.none { ActivityCompat.shouldShowRequestPermissionRationale(activity, it) }) {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()),
                )
            }
        }
    val platform =
        remember(context) {
            PlatformActions.create(
                context,
                requestPermissions = { onGranted ->
                    val missing = PermissionPolicy.missingPermissions(Build.VERSION.SDK_INT, ::isGranted)
                    if (missing.isEmpty()) {
                        onGranted()
                    } else {
                        pendingGrant[0] = onGranted
                        permissions.launch(missing.toTypedArray())
                    }
                },
                startPairingService = viewModel::startPairingService,
            )
        }

    DisposableEffect(viewModel, lifecycleOwner) {
        syncPermissions()
        viewModel.setForeground(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> viewModel.setForeground(true)
                    Lifecycle.Event.ON_STOP -> viewModel.setForeground(false)
                    Lifecycle.Event.ON_RESUME -> syncPermissions()
                    else -> Unit
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.setForeground(false)
        }
    }
    if (state.uninstallReady) {
        val failure = stringResource(R.string.uninstall_failed)
        val handled by rememberUpdatedState(viewModel::uninstallHandled)
        LaunchedEffect(Unit) {
            val result =
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_DELETE, "package:${context.packageName}".toUri()))
                }
            handled(if (result.isFailure) failure else null)
        }
    }
    val backStack = rememberNavBackStack(OverviewRoute)
    LaunchShortcutEffect(activity, state, viewModel) { BackStackNavigator(backStack).openTab(Tab.ACTIVITY) }
    CompositionLocalProvider(LocalPlatformActions provides platform) {
        AppShell(state, viewModel, backStack = backStack)
    }
}
