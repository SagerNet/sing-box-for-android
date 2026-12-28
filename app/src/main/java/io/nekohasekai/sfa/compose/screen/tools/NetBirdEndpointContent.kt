package io.nekohasekai.sfa.compose.screen.tools

import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Router
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import io.nekohasekai.libbox.NetBirdEndpointStatus
import io.nekohasekai.libbox.NetBirdExitNodeDefault
import io.nekohasekai.libbox.NetBirdExitNodeDisabled
import io.nekohasekai.libbox.NetBirdPeer
import io.nekohasekai.libbox.VPNEndpointStatus
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.compose.base.SelectableMessageDialog
import io.nekohasekai.sfa.compose.theme.LocalStatusColors

@Composable
internal fun NetBirdEndpointContent(
    navController: NavController,
    viewModel: NetBirdStatusViewModel,
    vpnViewModel: VPNStatusViewModel,
    initialStatus: VPNEndpointStatus,
) {
    val state by viewModel.uiState.collectAsState()
    state.subscriptionError?.let {
        SelectableMessageDialog(stringResource(R.string.error_title), it) { navController.navigateUp() }
        return
    }
    val endpoint = state.endpoint
    val status = endpoint?.status ?: initialStatus
    fun showPeer(peer: NetBirdPeer) {
        navController.navigate("tools/netbird/peer/${Uri.encode(peer.publicKey)}")
    }

    VPNSection(R.string.endpoint_status) {
        VPNSectionContent { VPNStatusRows(status) }
        if (endpoint != null && !endpoint.registered && status.state == "error") {
            EndpointItem(R.string.tailscale_reauthenticate, Icons.Default.Key, onClick = viewModel::login)
        }
        if (endpoint != null && endpoint.hasLocalPeer) {
            EndpointItem(R.string.tailscale_this_device, Icons.Default.Computer, endpoint.localPeer.displayName) {
                showPeer(endpoint.localPeer)
            }
            if (endpoint.hasExitNodeOptions) {
                EndpointItem(R.string.tailscale_exit_node, Icons.Default.Router, endpoint.exitNodeText()) {
                    navController.navigate("tools/netbird/exit_node")
                }
            }
            if (endpoint.networks.isNotEmpty()) {
                val count = endpoint.networks.count(state::isEnabled)
                EndpointItem(R.string.netbird_networks, Icons.Default.Lan, "$count/${endpoint.networks.size}") {
                    navController.navigate("tools/netbird/networks")
                }
            }
        }
    }
    VPNAuthentication(vpnViewModel, status)
    if (endpoint != null && endpoint.peers.isNotEmpty()) {
        Spacer(Modifier.height(16.dp))
        VPNSection(R.string.netbird_devices) {
            endpoint.peers.forEachIndexed { index, peer ->
                if (index > 0) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    )
                }
                PeerItem(
                    name = peer.displayName,
                    firstIP = peer.netBirdIPs.firstOrNull(),
                    indicator = { NetBirdConnectionIndicator(peer) },
                    badges = buildList {
                        if (peer.exitNodeOption) add(PeerBadge(stringResource(R.string.tailscale_exit_node), Color(0xFF2196F3)))
                        if (peer.expired) add(PeerBadge(stringResource(R.string.tailscale_expired), Color(0xFFF44336)))
                    },
                    onClick = { showPeer(peer) },
                )
            }
        }
    }
}

@Composable
private fun EndpointItem(
    @StringRes label: Int,
    icon: ImageVector,
    value: String? = null,
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(stringResource(label)) },
        leadingContent = { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        supportingContent = value?.let { { Text(it, maxLines = 1) } },
        trailingContent =
            if (value != null) {
                { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, modifier = Modifier.size(20.dp)) }
            } else {
                null
            },
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@Composable
internal fun NetBirdConnectionIndicator(peer: NetBirdPeer, size: Dp = 8.dp) {
    val colors = LocalStatusColors.current
    val dot = Modifier.size(size)
    Box(
        when (peer.connection) {
            "connected" -> dot.background(colors.good, CircleShape)
            "connecting" -> dot.background(colors.medium, CircleShape)
            "idle" -> dot.border(1.dp, colors.good, CircleShape)
            else -> dot.background(Color.Gray, CircleShape)
        },
    )
}

@Composable
private fun NetBirdEndpointStatus.exitNodeText(): String {
    val active = buildList {
        if (exitNode.hasIPv4) add(peerName(exitNode.iPv4.publicKey))
        if (exitNode.hasIPv6) add(peerName(exitNode.iPv6.publicKey))
    }
    return when {
        active.isNotEmpty() -> active.distinct().joinToString(", ")
        exitNode.selection.mode == NetBirdExitNodeDisabled -> stringResource(R.string.disabled)
        exitNode.error.isNotEmpty() -> stringResource(R.string.remote_unavailable)
        exitNode.selection.mode == NetBirdExitNodeDefault && exitNode.defaultExitNode.isEmpty() -> stringResource(R.string.default_text)
        status.state != "connected" -> exitNodeSelectionName
        else -> stringResource(R.string.tailscale_not_connected)
    }
}
