package dev.chralpha.pixelxsim.ui.setup

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.adb.ResolvedEndpoint
import dev.chralpha.pixelxsim.ui.AppActions
import dev.chralpha.pixelxsim.ui.AppUiState
import dev.chralpha.pixelxsim.ui.PendingAction
import dev.chralpha.pixelxsim.ui.components.ActionRow
import dev.chralpha.pixelxsim.ui.components.BusyIndicator
import dev.chralpha.pixelxsim.ui.components.SettingsGroup
import dev.chralpha.pixelxsim.ui.components.SettingsRow
import dev.chralpha.pixelxsim.ui.components.XsimDimens
import dev.chralpha.pixelxsim.ui.components.XsimScreen
import dev.chralpha.pixelxsim.ui.shell.LocalPlatformActions
import dev.chralpha.pixelxsim.ui.theme.XsimTheme

/** Lines stay readable on wide screens, where the flow is centred. */
private val MaxContentWidth = 640.dp

/**
 * The activation flow, shown instead of the tabs while no daemon is connected: four steps whose marks follow
 * what the app can verify ([stepMarks]), then starting over USB and reconnecting to a daemon that already runs.
 * Every action stays reachable whatever the marks say; while one runs, the others wait.
 */
@Composable
fun SetupScreen(
    state: AppUiState,
    actions: AppActions,
    modifier: Modifier = Modifier,
) {
    var manualPair by rememberSaveable { mutableStateOf(false) }
    XsimScreen(title = stringResource(R.string.setup_title), modifier = modifier) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(start = XsimDimens.PagePadding, end = XsimDimens.PagePadding, bottom = XsimDimens.PagePadding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier.widthIn(max = MaxContentWidth).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Intro()
                Steps(state, actions, onManualPair = { manualPair = true })
                OtherWays(state, actions)
            }
        }
    }
    if (manualPair) {
        ManualPairDialog(
            onDismiss = { manualPair = false },
            onSubmit = { host, port, code, connection ->
                manualPair = false
                actions.pairManually(host, port, code, connection)
            },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Intro() {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            Modifier.size(64.dp).clip(MaterialShapes.Cookie12Sided.toShape()).background(colors.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_developer_mode),
                contentDescription = null,
                modifier = Modifier.size(32.dp),
                tint = colors.onPrimaryContainer,
            )
        }
        Text(
            stringResource(R.string.setup_intro),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun Steps(
    state: AppUiState,
    actions: AppActions,
    onManualPair: () -> Unit,
) {
    val platform = LocalPlatformActions.current
    val marks = stepMarks(state)
    SettingsGroup {
        row {
            val mark = marks.getValue(SetupStep.PERMISSIONS)
            Step(
                SetupStep.PERMISSIONS,
                mark,
                title = stringResource(R.string.setup_permissions_title),
                body =
                    stringResource(
                        if (state.allPermissionsGranted) {
                            R.string.setup_permissions_done
                        } else {
                            R.string.setup_permissions_body
                        },
                    ),
                actions =
                    if (state.allPermissionsGranted) {
                        null
                    } else {
                        {
                            StepButton(
                                stringResource(R.string.setup_permissions_action),
                                R.drawable.ic_shield,
                                mark.emphasis,
                                onClick = { platform.requestPermissions {} },
                            )
                        }
                    },
            )
        }
        row {
            val mark = marks.getValue(SetupStep.WIRELESS_DEBUGGING)
            Step(
                SetupStep.WIRELESS_DEBUGGING,
                mark,
                title = stringResource(R.string.setup_wireless_title),
                body =
                    stringResource(
                        if (mark == StepMark.DONE) R.string.setup_wireless_done else R.string.setup_wireless_body,
                    ),
            ) {
                StepButton(
                    stringResource(R.string.setup_wireless_action),
                    R.drawable.ic_open_in_new,
                    mark.emphasis,
                    onClick = platform.openWirelessDebugging,
                )
            }
        }
        row {
            val mark = marks.getValue(SetupStep.PAIR)
            Step(
                SetupStep.PAIR,
                mark,
                title = stringResource(R.string.setup_pair_title),
                body = stringResource(R.string.setup_pair_body),
            ) {
                StepButton(
                    stringResource(R.string.setup_pair_action),
                    R.drawable.ic_link,
                    mark.emphasis,
                    onClick = platform.startPairing,
                    enabled = !state.busy,
                )
                StepButton(
                    stringResource(R.string.setup_pair_manual_action),
                    null,
                    Emphasis.TEXT,
                    onClick = onManualPair,
                    enabled = !state.busy,
                    busy = state.pending == PendingAction.Pair,
                )
            }
        }
        row {
            val mark = marks.getValue(SetupStep.START)
            Step(
                SetupStep.START,
                mark,
                title = stringResource(R.string.setup_start_title),
                body = stringResource(R.string.setup_start_body),
            ) {
                StartStatus(state, mark, onStart = actions::startWireless)
            }
        }
    }
}

/** Start on the discovered endpoint, or say why there is none yet. Announced as it changes. */
@Composable
private fun StartStatus(
    state: AppUiState,
    mark: StepMark,
    onStart: (ResolvedEndpoint) -> Unit,
) {
    Box(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        val endpoint = state.endpoint
        when {
            endpoint != null ->
                StepButton(
                    stringResource(R.string.setup_start_action, endpoint.host, endpoint.port),
                    R.drawable.ic_play_arrow,
                    mark.emphasis,
                    onClick = { onStart(endpoint) },
                    enabled = !state.busy,
                    busy = state.pending == PendingAction.StartDaemon,
                )
            state.localNetworkGranted ->
                Row(
                    Modifier.padding(vertical = 8.dp).semantics(mergeDescendants = true) {},
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    BusyIndicator()
                    Text(
                        stringResource(R.string.setup_start_searching),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            else ->
                Text(
                    stringResource(R.string.setup_start_needs_permission),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
        }
    }
}

@Composable
private fun OtherWays(
    state: AppUiState,
    actions: AppActions,
) {
    val reconnecting = state.pending == PendingAction.Reconnect
    SettingsGroup(title = stringResource(R.string.setup_other_title)) {
        row {
            UsbActivation(
                state.usbCommand,
                enabled = !state.busy,
                busy = reconnecting,
                onConnect = actions::reconnect,
            )
        }
        row {
            ActionRow(
                title = stringResource(R.string.setup_reconnect_title),
                onClick = actions::reconnect,
                summary = stringResource(R.string.setup_reconnect_summary),
                icon = R.drawable.ic_sync,
                enabled = !state.busy,
                trailing = if (reconnecting) ({ BusyIndicator() }) else null,
            )
        }
    }
}

/** USB activation folds open to the `adb shell` command, which can be selected or copied. */
@Composable
private fun UsbActivation(
    command: String,
    enabled: Boolean,
    busy: Boolean,
    onConnect: () -> Unit,
) {
    val platform = LocalPlatformActions.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    val expansion = stringResource(if (expanded) R.string.setup_expanded else R.string.setup_collapsed)
    val clipLabel = stringResource(R.string.setup_usb_clip_label)
    Column {
        Surface(
            onClick = { expanded = !expanded },
            color = Color.Transparent,
            modifier = Modifier.semantics { stateDescription = expansion },
        ) {
            SettingsRow(
                stringResource(R.string.setup_usb_title),
                summary = stringResource(R.string.setup_usb_summary),
                icon = R.drawable.ic_usb,
            ) {
                Icon(
                    painterResource(
                        if (expanded) R.drawable.ic_keyboard_arrow_up else R.drawable.ic_keyboard_arrow_down,
                    ),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        AnimatedVisibility(expanded) {
            Column(
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(R.string.setup_usb_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Surface(
                    Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = XsimTheme.surfaces.block,
                ) {
                    SelectionContainer {
                        Text(
                            command,
                            modifier = Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        )
                    }
                }
                ButtonRow {
                    StepButton(
                        stringResource(R.string.setup_usb_copy),
                        R.drawable.ic_content_copy,
                        Emphasis.TONAL,
                        onClick = { platform.copy(clipLabel, command) },
                    )
                    StepButton(
                        stringResource(R.string.setup_usb_connect),
                        R.drawable.ic_sync,
                        Emphasis.FILLED,
                        onClick = onConnect,
                        enabled = enabled,
                        busy = busy,
                    )
                }
            }
        }
    }
}

/** A numbered step: its mark, title and one explanation, then its actions. */
@Composable
private fun Step(
    step: SetupStep,
    mark: StepMark,
    title: String,
    body: String,
    actions: (@Composable FlowRowScope.() -> Unit)? = null,
) {
    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        StepBadge(step.ordinal + 1, mark)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                title,
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
            )
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (actions != null) ButtonRow(Modifier.padding(top = 8.dp), actions)
        }
    }
}

/** Done shows a check, the current step a filled number, later steps a quiet number. */
@Composable
private fun StepBadge(
    number: Int,
    mark: StepMark,
) {
    val colors = MaterialTheme.colorScheme
    val (container, content) =
        when (mark) {
            StepMark.DONE -> colors.primaryContainer to colors.onPrimaryContainer
            StepMark.CURRENT -> colors.primary to colors.onPrimary
            StepMark.UPCOMING -> XsimTheme.surfaces.block to colors.onSurfaceVariant
        }
    val label = stringResource(R.string.setup_step_number, number)
    val status =
        stringResource(
            when (mark) {
                StepMark.DONE -> R.string.setup_step_done
                StepMark.CURRENT -> R.string.setup_step_current
                StepMark.UPCOMING -> R.string.setup_step_upcoming
            },
        )
    Box(
        Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(container)
            .clearAndSetSemantics {
                contentDescription = label
                stateDescription = status
            },
        contentAlignment = Alignment.Center,
    ) {
        if (mark == StepMark.DONE) {
            Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), tint = content)
        } else {
            Text(number.toString(), style = MaterialTheme.typography.labelLarge, color = content)
        }
    }
}

@Composable
private fun ButtonRow(
    modifier: Modifier = Modifier,
    content: @Composable FlowRowScope.() -> Unit,
) {
    FlowRow(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

private enum class Emphasis { FILLED, TONAL, TEXT }

/** The current step's main action is filled; the others are tonal. */
private val StepMark.emphasis: Emphasis get() = if (this == StepMark.CURRENT) Emphasis.FILLED else Emphasis.TONAL

/** A labelled button with an optional leading icon; [busy] puts progress where the icon goes. */
@Composable
private fun StepButton(
    text: String,
    @DrawableRes icon: Int?,
    emphasis: Emphasis,
    onClick: () -> Unit,
    enabled: Boolean = true,
    busy: Boolean = false,
) {
    val leading = busy || icon != null
    val content: @Composable RowScope.() -> Unit = {
        if (busy) {
            BusyIndicator(Modifier.size(ButtonDefaults.IconSize))
        } else if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
        }
        if (leading) Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(text)
    }
    val padding =
        when {
            emphasis != Emphasis.TEXT && leading -> ButtonDefaults.ButtonWithIconContentPadding
            emphasis != Emphasis.TEXT -> ButtonDefaults.ContentPadding
            leading -> ButtonDefaults.TextButtonWithIconContentPadding
            else -> ButtonDefaults.TextButtonContentPadding
        }
    when (emphasis) {
        Emphasis.FILLED -> Button(onClick, enabled = enabled, contentPadding = padding, content = content)
        Emphasis.TONAL -> FilledTonalButton(onClick, enabled = enabled, contentPadding = padding, content = content)
        Emphasis.TEXT -> TextButton(onClick, enabled = enabled, contentPadding = padding, content = content)
    }
}
