package io.nekohasekai.sfa.compose.screen.tools

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.webkit.WebViewFeature
import io.nekohasekai.libbox.VPNAuthChallenge
import io.nekohasekai.libbox.VPNAuthFormField
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.compose.base.UiEvent
import io.nekohasekai.sfa.compose.component.qr.QRCodeDialog
import io.nekohasekai.sfa.compose.util.QRCodeGenerator
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VPNAuthChallengeContent(viewModel: VPNStatusViewModel, challenge: VPNAuthChallenge) {
    val scope = rememberCoroutineScope()
    val target = challenge.target
    val fields = challenge.form.fields
    val values = remember {
        mutableStateMapOf<String, String>().apply {
            for (field in fields) put(field.submissionKey, field.value)
        }
    }
    var showBrowser by remember { mutableStateOf(false) }
    var submitting by remember { mutableStateOf(false) }
    var submitted by remember { mutableStateOf(false) }

    fun submit(action: suspend () -> Boolean) {
        submitting = true
        scope.launch {
            submitted = action()
            submitting = false
        }
    }

    val browserAvailable = remember {
        challenge.hasBrowser && !challenge.browser.hasHeaders && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
    }
    val error = when {
        challenge.error.isNotEmpty() -> challenge.error
        challenge.hasBrowser && !browserAvailable -> stringResource(R.string.endpoint_browser_unavailable)
        else -> ""
    }
    LaunchedEffect(error) {
        if (error.isNotEmpty()) viewModel.sendGlobalEvent(UiEvent.ErrorMessage(error))
    }
    if (challenge.banner.isNotEmpty()) {
        Text(
            challenge.banner,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (challenge.message.isNotEmpty()) {
        Text(challenge.message, style = MaterialTheme.typography.bodyMedium)
    }
    if (challenge.deadline > 0) AuthCountdown(challenge.deadline)
    if (submitted) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
            )
            Text(stringResource(R.string.endpoint_verifying))
        }
    } else {
        for (field in fields) {
            AuthFormFieldInput(
                field = field,
                value = values.getValue(field.submissionKey),
                onValueChange = { values[field.submissionKey] = it },
                enabled = !submitting,
            )
        }
    }
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
    ) {
        OutlinedButton(
            onClick = { viewModel.cancelChallenge(target) },
            enabled = !submitting,
        ) {
            Text(stringResource(R.string.cancel))
        }
        if (!submitted) {
            when {
                challenge.hasForm -> Button(
                    onClick = { submit { viewModel.submitFormResponse(target, values.toMap()) } },
                    enabled = !submitting,
                ) {
                    Text(stringResource(if (fields.isEmpty()) R.string.endpoint_continue else R.string.endpoint_submit))
                }
                browserAvailable -> Button(
                    onClick = { showBrowser = true },
                    enabled = !submitting,
                ) {
                    Text(stringResource(R.string.endpoint_continue))
                }
                challenge.openURL.isNotEmpty() -> AuthURLActions(challenge.openURL)
            }
        }
    }
    if (showBrowser) {
        VPNBrowserDialog(
            request = challenge.browser,
            onDismiss = { showBrowser = false },
            onResult = { result ->
                showBrowser = false
                submit { viewModel.submitBrowserResponse(target, result) }
            },
            onError = { message ->
                showBrowser = false
                viewModel.sendGlobalEvent(UiEvent.ErrorMessage(message))
            },
        )
    }
}

@Composable
private fun AuthCountdown(deadline: Long) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    LaunchedEffect(deadline) {
        while (now < deadline) {
            delay(1000)
            now = System.currentTimeMillis() / 1000
        }
    }
    val seconds = (deadline - now).coerceAtLeast(0)
    Text(
        String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60),
        style = MaterialTheme.typography.labelLarge,
        color = if (seconds == 0L) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.tertiary,
    )
}

@Composable
private fun AuthURLActions(url: String) {
    val context = LocalContext.current
    var showQRCode by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }) {
        Text(stringResource(R.string.endpoint_open_auth_url))
    }
    OutlinedButton(onClick = { showQRCode = true }) {
        Text(stringResource(R.string.endpoint_open_auth_url_qr_code))
    }
    if (showQRCode) {
        QRCodeDialog(
            bitmap = QRCodeGenerator.rememberBitmap(url),
            onDismiss = { showQRCode = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AuthFormFieldInput(
    field: VPNAuthFormField,
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
) {
    when (field.kind) {
        "select" -> {
            var expanded by remember { mutableStateOf(false) }
            ExposedDropdownMenuBox(
                expanded = expanded,
                onExpandedChange = { expanded = it },
            ) {
                OutlinedTextField(
                    value = field.options.firstOrNull { it.value == value }?.label ?: value,
                    onValueChange = {},
                    readOnly = true,
                    enabled = enabled,
                    label = { Text(field.label) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                    modifier = Modifier
                        .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled)
                        .fillMaxWidth(),
                )
                ExposedDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                ) {
                    for (option in field.options) {
                        DropdownMenuItem(
                            text = { Text(option.label) },
                            onClick = {
                                onValueChange(option.value)
                                expanded = false
                            },
                        )
                    }
                }
            }
        }

        else -> {
            val password = field.kind == "password"
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                label = { Text(field.label) },
                singleLine = true,
                enabled = enabled,
                visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (password) KeyboardType.Password else KeyboardType.Text,
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
