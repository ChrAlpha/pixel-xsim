package dev.chralpha.pixelxsim.ui.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.adb.ResolvedEndpoint
import dev.chralpha.pixelxsim.ui.theme.XsimTheme

internal enum class ManualPairField { PAIRING_ADDRESS, CODE, CONNECTION_ADDRESS }

internal sealed interface ManualPairInput {
    data class Valid(
        val pairing: ResolvedEndpoint,
        val code: String,
        /** Where to start the daemon after pairing; null lets the app discover it. */
        val connection: ResolvedEndpoint?,
    ) : ManualPairInput

    data class Invalid(
        val fields: Set<ManualPairField>,
    ) : ManualPairInput
}

/** `host:port` as Wireless debugging shows it; IPv6 hosts may be bracketed. Null when either part is unusable. */
internal fun parseHostPort(text: String): ResolvedEndpoint? {
    val trimmed = text.trim()
    val host = trimmed.substringBeforeLast(':', "").removePrefix("[").removeSuffix("]")
    val port = trimmed.substringAfterLast(':', "").toIntOrNull()
    return if (host.isBlank() || port == null || port !in 1..65535) null else ResolvedEndpoint(host, port)
}

/** Reads the manual pairing form; the connection address is optional, the other fields are required. */
internal fun parseManualPair(
    pairingAddress: String,
    code: String,
    connectionAddress: String,
): ManualPairInput {
    val pairing = parseHostPort(pairingAddress)
    val codeValid = code.length == 6 && code.all(Char::isDigit)
    val connection = connectionAddress.takeIf { it.isNotBlank() }?.let(::parseHostPort)
    val invalid =
        buildSet {
            if (pairing == null) add(ManualPairField.PAIRING_ADDRESS)
            if (!codeValid) add(ManualPairField.CODE)
            if (connectionAddress.isNotBlank() && connection == null) add(ManualPairField.CONNECTION_ADDRESS)
        }
    return if (pairing != null && invalid.isEmpty()) {
        ManualPairInput.Valid(pairing, code, connection)
    } else {
        ManualPairInput.Invalid(invalid)
    }
}

/**
 * Pairs with the address and code from Settings › Wireless debugging › Pair device with pairing code, for when the
 * pairing notification or network discovery does not work. Fields are checked on submit; an invalid field shows
 * why until it is edited.
 */
@Composable
internal fun ManualPairDialog(
    onDismiss: () -> Unit,
    onSubmit: (host: String, port: Int, code: String, connection: ResolvedEndpoint?) -> Unit,
) {
    var pairingAddress by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var connectionAddress by rememberSaveable { mutableStateOf("") }
    var invalid by remember { mutableStateOf(emptySet<ManualPairField>()) }
    val submit = {
        when (val input = parseManualPair(pairingAddress, code, connectionAddress)) {
            is ManualPairInput.Valid -> onSubmit(input.pairing.host, input.pairing.port, input.code, input.connection)
            is ManualPairInput.Invalid -> invalid = input.fields
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = XsimTheme.surfaces.card,
        title = { Text(stringResource(R.string.setup_manual_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.setup_manual_body), style = MaterialTheme.typography.bodyMedium)
                FormField(
                    value = pairingAddress,
                    onValueChange = {
                        pairingAddress = it
                        invalid -= ManualPairField.PAIRING_ADDRESS
                    },
                    label = stringResource(R.string.setup_manual_pairing_address),
                    error = stringResource(R.string.setup_manual_error_pairing),
                    isError = ManualPairField.PAIRING_ADDRESS in invalid,
                    keyboardType = KeyboardType.Uri,
                )
                FormField(
                    value = code,
                    onValueChange = {
                        code = it.filter(Char::isDigit).take(6)
                        invalid -= ManualPairField.CODE
                    },
                    label = stringResource(R.string.pairing_code),
                    error = stringResource(R.string.setup_manual_error_code),
                    isError = ManualPairField.CODE in invalid,
                    keyboardType = KeyboardType.NumberPassword,
                )
                FormField(
                    value = connectionAddress,
                    onValueChange = {
                        connectionAddress = it
                        invalid -= ManualPairField.CONNECTION_ADDRESS
                    },
                    label = stringResource(R.string.setup_manual_connection_address),
                    error = stringResource(R.string.setup_manual_error_connection),
                    isError = ManualPairField.CONNECTION_ADDRESS in invalid,
                    keyboardType = KeyboardType.Uri,
                    hint = stringResource(R.string.setup_manual_connection_hint),
                    onDone = submit,
                )
            }
        },
        confirmButton = { TextButton(onClick = submit) { Text(stringResource(R.string.setup_manual_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun FormField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    error: String,
    isError: Boolean,
    keyboardType: KeyboardType,
    hint: String? = null,
    /** Set on the last field: the keyboard's action key submits the form. */
    onDone: (() -> Unit)? = null,
) {
    val supporting = if (isError) error else hint
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        supportingText = supporting?.let { { Text(it) } },
        isError = isError,
        singleLine = true,
        keyboardOptions =
            KeyboardOptions(
                keyboardType = keyboardType,
                imeAction =
                    if (onDone ==
                        null
                    ) {
                        ImeAction.Next
                    } else {
                        ImeAction.Done
                    },
            ),
        keyboardActions = if (onDone == null) KeyboardActions.Default else KeyboardActions(onDone = { onDone() }),
    )
}
