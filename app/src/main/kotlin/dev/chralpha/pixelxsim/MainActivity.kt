package dev.chralpha.pixelxsim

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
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
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    fun requestPermissions() {
        val wanted =
            listOfNotNull(
                PermissionPolicy.requiredLocalNetworkPermission(Build.VERSION.SDK_INT),
                if (PermissionPolicy.requiresNotificationPermission(Build.VERSION.SDK_INT)) {
                    "android.permission.POST_NOTIFICATIONS"
                } else {
                    null
                },
            ).filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isNotEmpty()) permissions.launch(wanted.toTypedArray())
    }
    DisposableEffect(viewModel) {
        viewModel.setForeground(true)
        onDispose { viewModel.setForeground(false) }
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
                    val missing =
                        listOfNotNull(
                            PermissionPolicy.requiredLocalNetworkPermission(Build.VERSION.SDK_INT),
                            if (PermissionPolicy.requiresNotificationPermission(
                                    Build.VERSION.SDK_INT,
                                )
                            ) {
                                "android.permission.POST_NOTIFICATIONS"
                            } else {
                                null
                            },
                        ).any { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
                    if (missing) {
                        requestPermissions()
                    } else {
                        viewModel.startPairingService()
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                    }
                },
                onManualPair = { manualPair = true },
                onStartWireless = { endpoint -> viewModel.startWireless(endpoint.host, endpoint.port) },
                onReconnect = viewModel::reconnect,
                usbCommand = viewModel.usbCommand(),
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
