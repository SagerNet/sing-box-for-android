package io.nekohasekai.sfa.compose.screen.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import io.nekohasekai.libbox.NATFilteringAddressAndPortDependent
import io.nekohasekai.libbox.NATFilteringAddressDependent
import io.nekohasekai.libbox.NATFilteringEndpointIndependent
import io.nekohasekai.libbox.NATMappingAddressAndPortDependent
import io.nekohasekai.libbox.NATMappingAddressDependent
import io.nekohasekai.libbox.NATMappingEndpointIndependent
import io.nekohasekai.libbox.STUNPhaseBinding
import io.nekohasekai.libbox.STUNPhaseDone
import io.nekohasekai.libbox.STUNPhaseNATFiltering
import io.nekohasekai.libbox.STUNPhaseNATMapping
import io.nekohasekai.libbox.formatNATFiltering
import io.nekohasekai.libbox.formatNATMapping
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.compose.theme.LocalStatusColors
import io.nekohasekai.sfa.compose.topbar.LocalScaffoldPadding
import io.nekohasekai.sfa.compose.topbar.OverrideTopBar
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.utils.RemoteControlManager

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun STUNTestScreen(
    navController: NavController,
    serviceStatus: Status = Status.Stopped,
    viewModel: STUNTestViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val remoteServer by RemoteControlManager.remoteServer.collectAsState()
    val remoteConnected by RemoteControlManager.isConnected.collectAsState()
    val serviceAvailable = remoteServer != null || serviceStatus == Status.Started
    val vpnRunning =
        if (remoteServer != null) remoteConnected else serviceStatus == Status.Started

    var showServerDialog by remember { mutableStateOf(false) }

    OverrideTopBar {
        TopAppBar(
            title = { Text(stringResource(R.string.stun_test)) },
            navigationIcon = {
                IconButton(onClick = { navController.navigateUp() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                }
            },
        )
    }

    LaunchedEffect(vpnRunning) {
        if (!vpnRunning) {
            viewModel.onVpnDisconnected()
        }
    }

    val selectedOutboundResult = navController.currentBackStackEntry
        ?.savedStateHandle
        ?.getStateFlow("selected_outbound", state.selectedOutbound)
        ?.collectAsState()
    LaunchedEffect(selectedOutboundResult?.value) {
        selectedOutboundResult?.value?.let { viewModel.selectOutbound(it) }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (state.isRunning) {
                viewModel.cancelTest()
            }
        }
    }

    if (showServerDialog) {
        ServerEditDialog(
            currentServer = state.server,
            onServerChanged = { viewModel.updateServer(it) },
            onDismiss = { showServerDialog = false },
        )
    }

    val scaffoldPadding = LocalScaffoldPadding.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .verticalScroll(rememberScrollState())
            .padding(scaffoldPadding)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
            ),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.tool_configuration),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { showServerDialog = true },
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.stun_server),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                state.server,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (vpnRunning) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    )
                    OutboundPickerRow(
                        selectedOutbound = state.selectedOutbound,
                        onClick = {
                            navController.navigate(
                                "tools/outbound_picker/${android.net.Uri.encode(state.selectedOutbound)}",
                            )
                        },
                    )
                }
            }
        }

        if (state.isRunning) {
            Button(
                onClick = { viewModel.cancelTest() },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                ),
            ) {
                Text(stringResource(R.string.stun_cancel))
            }
        } else {
            Button(
                onClick = { viewModel.startTest(serviceAvailable) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.stun_start))
            }
        }

        if (state.phase >= 0) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.3f),
                ),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.tool_results),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )

                    ResultItem(
                        label = stringResource(R.string.stun_external_address),
                        value = state.externalAddr.ifEmpty { null },
                        isActive = state.phase == STUNPhaseBinding,
                        isRunning = state.isRunning,
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    )
                    ResultItem(
                        label = stringResource(R.string.stun_latency),
                        value = if (state.latencyMs > 0) "${state.latencyMs} ms" else null,
                        isActive = state.phase == STUNPhaseBinding,
                        isRunning = state.isRunning,
                    )
                    if (state.phase == STUNPhaseDone && !state.natTypeSupported) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        )
                        ResultItem(
                            label = stringResource(R.string.stun_nat_type_detection),
                            value = stringResource(R.string.stun_nat_not_supported),
                            isActive = false,
                            isRunning = false,
                        )
                    } else {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        )
                        ResultItem(
                            label = stringResource(R.string.stun_nat_mapping),
                            value = if (state.natMapping > 0) formatNATMapping(state.natMapping) else null,
                            isActive = state.phase == STUNPhaseNATMapping,
                            isRunning = state.isRunning,
                            valueColor = if (state.natMapping > 0) natMappingColor(state.natMapping) else null,
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        )
                        ResultItem(
                            label = stringResource(R.string.stun_nat_filtering),
                            value = if (state.natFiltering > 0) formatNATFiltering(state.natFiltering) else null,
                            isActive = state.phase == STUNPhaseNATFiltering,
                            isRunning = state.isRunning,
                            valueColor = if (state.natFiltering > 0) natFilteringColor(state.natFiltering) else null,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun natMappingColor(value: Int): Color = when (value) {
    NATMappingEndpointIndependent -> LocalStatusColors.current.good
    NATMappingAddressDependent -> LocalStatusColors.current.medium
    NATMappingAddressAndPortDependent -> LocalStatusColors.current.bad
    else -> Color.Unspecified
}

@Composable
private fun natFilteringColor(value: Int): Color = when (value) {
    NATFilteringEndpointIndependent -> LocalStatusColors.current.good
    NATFilteringAddressDependent -> LocalStatusColors.current.medium
    NATFilteringAddressAndPortDependent -> LocalStatusColors.current.bad
    else -> Color.Unspecified
}

@Composable
private fun ServerEditDialog(
    currentServer: String,
    onServerChanged: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(currentServer) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.stun_server)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = {
                onServerChanged(text)
                onDismiss()
            }) {
                Text(stringResource(android.R.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}
