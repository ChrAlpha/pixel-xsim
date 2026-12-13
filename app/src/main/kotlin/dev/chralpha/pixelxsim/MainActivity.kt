package dev.chralpha.pixelxsim

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.chralpha.pixelxsim.ui.DashboardScreen
import dev.chralpha.pixelxsim.ui.MainViewModel
import dev.chralpha.pixelxsim.ui.ManualPairDialog
import dev.chralpha.pixelxsim.ui.PermissionPolicy

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        androidx.core.view.WindowCompat
            .setDecorFitsSystemWindows(window, false)
        setContent { PixelXsimApp() }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun PixelXsimApp(viewModel: MainViewModel = viewModel()) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val refreshDescription = stringResource(R.string.refresh)
    val developerOptionsDescription = stringResource(R.string.developer_options)
    val colorScheme =
        if (androidx.compose.foundation.isSystemInDarkTheme()) {
            dynamicDarkColorScheme(context)
        } else {
            dynamicLightColorScheme(context)
        }
    var manualPair by remember { mutableStateOf(false) }
    var pendingPairAfterGrant by rememberSaveable { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = context as Activity

    fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun syncPermissions() {
        viewModel.updatePermissions(
            PermissionPolicy.hasLocalNetworkPermission(Build.VERSION.SDK_INT, ::isGranted),
            PermissionPolicy.hasNotificationPermission(Build.VERSION.SDK_INT, ::isGranted),
        )
    }

    fun startPairing() {
        pendingPairAfterGrant = false
        viewModel.startPairingService()
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
    }

    val permissions =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            syncPermissions()
            val missing = PermissionPolicy.missingPermissions(Build.VERSION.SDK_INT, ::isGranted)
            if (missing.isEmpty()) {
                if (pendingPairAfterGrant) startPairing()
            } else {
                pendingPairAfterGrant = false
                if (missing.none { ActivityCompat.shouldShowRequestPermissionRationale(activity, it) }) {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            "package:${context.packageName}".toUri(),
                        ),
                    )
                }
            }
        }

    fun requestPermissions() {
        val wanted = PermissionPolicy.missingPermissions(Build.VERSION.SDK_INT, ::isGranted)
        if (wanted.isNotEmpty()) permissions.launch(wanted.toTypedArray())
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
        LaunchedEffect(Unit) {
            val result =
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_DELETE, "package:${context.packageName}".toUri()))
                }
            viewModel.uninstallHandled(if (result.isFailure) failure else null)
        }
    }
    MaterialTheme(colorScheme = colorScheme) {
        Scaffold(topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    IconButton(
                        onClick = viewModel::refresh,
                        modifier = Modifier.semantics { contentDescription = refreshDescription },
                    ) {
                        Text("↻", color = MaterialTheme.colorScheme.primary)
                    }
                    IconButton(
                        onClick = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) },
                        modifier =
                            Modifier.semantics {
                                contentDescription = developerOptionsDescription
                            },
                    ) {
                        Text("⚙", color = MaterialTheme.colorScheme.primary)
                    }
                },
            )
        }) { padding ->
            DashboardScreen(
                state = state,
                modifier = Modifier.padding(padding),
                onGrantPermissions = ::requestPermissions,
                onPair = {
                    if (PermissionPolicy.missingPermissions(Build.VERSION.SDK_INT, ::isGranted).isNotEmpty()) {
                        pendingPairAfterGrant = true
                        requestPermissions()
                    } else {
                        startPairing()
                    }
                },
                onManualPair = { manualPair = true },
                onStartWireless = { endpoint -> viewModel.startWireless(endpoint.host, endpoint.port) },
                onReconnect = viewModel::reconnect,
                usbCommand = viewModel.usbCommand(),
                onConfirmPair = viewModel::confirmPair,
                onNetworkSettings = { context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) },
                onRestore = viewModel::restoreChanges,
                onReset = viewModel::resetCarrierConfig,
                onUninstall = viewModel::prepareUninstall,
                onDismissRecovery = viewModel::dismissRecovery,
                onFixAll = viewModel::fixAll,
                onKick = viewModel::kickIwlan,
                onWatchdog = viewModel::toggleWatchdog,
                onGoogleVpn = viewModel::toggleGoogleVpnExclusion,
                onSwitches = viewModel::toggleSubSwitches,
                onStop = viewModel::stopDaemon,
            )
        }
        if (manualPair) {
            ManualPairDialog(onDismiss = { manualPair = false }, onSubmit = { host, port, code, connection ->
                manualPair = false
                viewModel.pairManually(host, port, code, connection)
            })
        }
    }
}
