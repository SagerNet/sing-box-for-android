package io.nekohasekai.sfa.compose.screen.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import io.nekohasekai.libbox.formatFQDN
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.compose.topbar.LocalScaffoldPadding
import io.nekohasekai.sfa.compose.topbar.OverrideTopBar
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetBirdPeerScreen(navController: NavController, viewModel: NetBirdStatusViewModel, publicKey: String) {
    val state by viewModel.uiState.collectAsState()
    val endpoint = state.endpoint
    val isSelf = endpoint?.hasLocalPeer == true && endpoint.localPeer.publicKey == publicKey
    val peer = if (isSelf) endpoint.localPeer else endpoint?.peers?.firstOrNull { it.publicKey == publicKey }
    if (endpoint == null || peer == null) {
        if (endpoint != null || state.subscriptionError != null) LaunchedEffect(Unit) { navController.navigateUp() }
        return
    }
    OverrideTopBar {
        TopAppBar(
            title = {
                Column {
                    Text(peer.displayName, style = MaterialTheme.typography.titleMedium)
                    if (!isSelf) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            NetBirdConnectionIndicator(peer, 6.dp)
                            val label = when (peer.connection) {
                                "connected" -> stringResource(R.string.tailscale_connected)
                                "connecting" -> stringResource(R.string.tailscale_ping_connecting)
                                "idle" -> stringResource(R.string.netbird_idle)
                                else -> stringResource(R.string.tailscale_not_connected)
                            }
                            Text(
                                label,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            },
            navigationIcon = {
                IconButton(onClick = { navController.navigateUp() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.content_description_back))
                }
            },
        )
    }

    var copiedAddress by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(copiedAddress) {
        if (copiedAddress != null) {
            delay(2000)
            copiedAddress = null
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .verticalScroll(rememberScrollState())
            .padding(LocalScaffoldPadding.current)
            .padding(vertical = 8.dp),
    ) {
        if (isSelf) {
            VPNSection(R.string.tailscale_network) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.tailscale_logout), color = MaterialTheme.colorScheme.error) },
                    leadingContent = {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    },
                    modifier = Modifier.clickable(onClick = viewModel::logout),
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
            Spacer(Modifier.height(16.dp))
        }
        VPNSection(R.string.netbird_addresses) {
            VPNSectionContent {
                if (peer.fqdn.isNotEmpty()) {
                    AddressRow(formatFQDN(peer.fqdn), stringResource(R.string.netbird_fqdn), copiedAddress) { copiedAddress = it }
                }
                for (ip in peer.netBirdIPs) {
                    val label = if (ip.contains(':')) R.string.endpoint_ipv6 else R.string.endpoint_ipv4
                    AddressRow(ip, stringResource(label), copiedAddress) { copiedAddress = it }
                }
            }
        }
        if (!isSelf && !peer.expired) {
            val ping: NetBirdPingViewModel = viewModel()
            val pingState by ping.uiState.collectAsState()
            DisposableEffect(ping) { onDispose { ping.stop() } }
            val result = pingState.lastResult
            PeerPingSection(
                isRunning = pingState.isRunning,
                latencyHistory = pingState.latencyHistory,
                connection = when {
                    peer.connection == "connected" -> if (peer.relayed) PeerConnection.Relay(peer.relayServer) else PeerConnection.Direct(peer.endpoint)
                    result == null -> null
                    result.isDirect -> PeerConnection.Direct(result.endpoint)
                    else -> PeerConnection.Relay(result.relayServer)
                },
                error = pingState.error,
                onToggle = {
                    if (pingState.isRunning) ping.stop() else ping.start(viewModel.endpointTag, publicKey)
                },
            )
        }
        if (!isSelf && (peer.expired || peer.exitNodeOption)) {
            Spacer(Modifier.height(16.dp))
            VPNSection(R.string.tailscale_details) {
                VPNSectionContent {
                    if (peer.expired) {
                        DetailRow(
                            stringResource(R.string.tailscale_key_expiry),
                            stringResource(R.string.tailscale_expired),
                            MaterialTheme.colorScheme.error,
                        )
                    }
                    if (peer.exitNodeOption) {
                        DetailRow(
                            stringResource(R.string.tailscale_exit_node),
                            stringResource(if (peer.exitNode) R.string.tailscale_active else R.string.tailscale_available),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
