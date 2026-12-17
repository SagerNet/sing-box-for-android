package io.nekohasekai.sfa.compose.screen.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.webkit.WebViewFeature
import io.nekohasekai.libbox.VPNAuthChallenge
import io.nekohasekai.libbox.VPNAuthFormField
import io.nekohasekai.libbox.VPNEndpointStatus
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.compose.base.UiEvent
import kotlinx.coroutines.launch

@Composable
internal fun VPNAuthentication(viewModel: VPNStatusViewModel, endpoint: VPNEndpointStatus) {
    val challenge = endpoint.authChallenge.takeIf { endpoint.hasAuthChallenge }
    val error = challenge?.error?.takeIf { it.isNotEmpty() } ?: endpoint.error
    LaunchedEffect(challenge?.target, error) {
        if (error.isNotEmpty()) viewModel.sendGlobalEvent(UiEvent.ErrorMessage(error))
    }
    if (challenge == null) return
    val hasInput = challenge.hasForm || challenge.hasBrowser
    val hasContent = hasInput || challenge.username.isNotEmpty() || challenge.banner.isNotEmpty() || challenge.message.isNotEmpty()
    val links = challenge.links.takeIf { challenge.hasLinks && (it.urls.isNotEmpty() || it.canRequestDeviceCode) }
    if (!hasContent && links == null) return

    Spacer(Modifier.height(16.dp))
    VPNSection(R.string.endpoint_authentication) {
        key(challenge.target) {
            if (hasContent) {
                VPNSectionContent {
                    EndpointInfoRow(challenge.username, R.string.endpoint_username)
                    if (challenge.banner.isNotEmpty()) {
                        SelectionContainer {
                            Text(
                                challenge.banner,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (challenge.message.isNotEmpty()) {
                        SelectionContainer {
                            Text(challenge.message, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    if (hasInput) VPNAuthInput(viewModel, challenge)
                }
            }
            if (links != null) {
                VPNAuthLinkItems(links) { viewModel.requestDeviceCode(challenge.target) }
            }
        }
    }
}

@Composable
private fun ColumnScope.VPNAuthInput(viewModel: VPNStatusViewModel, challenge: VPNAuthChallenge) {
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
    if (challenge.hasBrowser && !browserAvailable && challenge.error.isEmpty()) {
        val error = stringResource(R.string.endpoint_browser_unavailable)
        LaunchedEffect(error) { viewModel.sendGlobalEvent(UiEvent.ErrorMessage(error)) }
    }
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
        return
    }
    for (field in fields) {
        AuthFormFieldInput(
            field = field,
            value = values.getValue(field.submissionKey),
            onValueChange = { values[field.submissionKey] = it },
            enabled = !submitting,
        )
    }
    if (challenge.hasForm) {
        Button(
            onClick = { submit { viewModel.submitFormResponse(target, values.toMap()) } },
            enabled = !submitting,
            modifier = Modifier.align(Alignment.End),
        ) {
            Text(stringResource(if (fields.isEmpty()) R.string.endpoint_continue else R.string.endpoint_submit))
        }
    } else if (challenge.hasBrowser) {
        Button(
            onClick = { showBrowser = true },
            enabled = browserAvailable && !submitting,
            modifier = Modifier.align(Alignment.End),
        ) {
            Text(stringResource(R.string.endpoint_continue))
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
