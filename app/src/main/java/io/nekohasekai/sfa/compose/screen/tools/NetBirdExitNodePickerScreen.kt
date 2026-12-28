package io.nekohasekai.sfa.compose.screen.tools

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import io.nekohasekai.libbox.NetBirdActiveExitNode
import io.nekohasekai.libbox.NetBirdExitNodeDefault
import io.nekohasekai.libbox.NetBirdExitNodeDisabled
import io.nekohasekai.libbox.NetBirdExitNodeNetwork
import io.nekohasekai.libbox.NetBirdExitNodePeer
import io.nekohasekai.libbox.NetBirdExitNodeSelection
import io.nekohasekai.libbox.NetBirdExitNodeStatus
import io.nekohasekai.libbox.NetBirdPeer
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.compose.theme.LocalStatusColors
import io.nekohasekai.sfa.compose.topbar.LocalScaffoldPadding
import io.nekohasekai.sfa.compose.topbar.OverrideTopBar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetBirdExitNodePickerScreen(navController: NavController, viewModel: NetBirdStatusViewModel) {
    OverrideTopBar {
        TopAppBar(
            title = { Text(stringResource(R.string.tailscale_exit_node)) },
            navigationIcon = {
                IconButton(onClick = { navController.navigateUp() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.content_description_back))
                }
            },
        )
    }
    val state by viewModel.uiState.collectAsState()
    val endpoint = state.endpoint
    if (endpoint == null || !endpoint.hasLocalPeer) {
        if (endpoint != null || state.subscriptionError != null) LaunchedEffect(Unit) { navController.navigateUp() }
        return
    }
    var search by rememberSaveable { mutableStateOf("") }
    val exitNode = endpoint.exitNode
    val current = exitNode.selection
    val peers = endpoint.peers.filter { it.exitNodeOption }
    val missing = when (current.mode) {
        NetBirdExitNodeNetwork -> endpoint.exitNodes.none { it.id == current.networkID }
        NetBirdExitNodePeer -> peers.none { it.publicKey == current.publicKey }
        else -> false
    }
    fun select(selection: NetBirdExitNodeSelection) {
        viewModel.setExitNode(selection) { navController.navigateUp() }
    }
    Column(Modifier.fillMaxSize().padding(LocalScaffoldPadding.current)) {
        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            placeholder = { Text(stringResource(R.string.search)) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
        )
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                ExitNodeRow(
                    title = stringResource(R.string.default_text),
                    selection = NetBirdExitNodeSelection(NetBirdExitNodeDefault, "", ""),
                    status = exitNode,
                    onSelect = ::select,
                    subtitle = exitNode.defaultExitNode,
                )
                ExitNodeRow(
                    title = stringResource(R.string.disabled),
                    selection = NetBirdExitNodeSelection(NetBirdExitNodeDisabled, "", ""),
                    status = exitNode,
                    onSelect = ::select,
                )
                if (missing) ExitNodeRow(endpoint.exitNodeSelectionName, current, exitNode, ::select)
            }
            val networks = endpoint.exitNodes.filter { it.id.contains(search, ignoreCase = true) }
            if (networks.isNotEmpty()) {
                item { PeerSectionHeader(stringResource(R.string.netbird_networks)) }
                items(networks, key = { "network:${it.id}" }) { network ->
                    ExitNodeRow(
                        title = network.id,
                        selection = NetBirdExitNodeSelection(NetBirdExitNodeNetwork, network.id, ""),
                        status = exitNode,
                        onSelect = ::select,
                    )
                }
            }
            val matches = peers.filter { it.displayName.contains(search, ignoreCase = true) }
            if (matches.isNotEmpty()) {
                item { PeerSectionHeader(stringResource(R.string.netbird_devices)) }
                items(matches, key = { "peer:${it.publicKey}" }) { peer ->
                    ExitNodeRow(
                        title = peer.displayName,
                        selection = NetBirdExitNodeSelection(NetBirdExitNodePeer, "", peer.publicKey),
                        status = exitNode,
                        onSelect = ::select,
                        subtitle = peer.netBirdIPs.firstOrNull().orEmpty(),
                        peer = peer,
                    )
                }
            }
        }
    }
}

@Composable
private fun ExitNodeRow(
    title: String,
    selection: NetBirdExitNodeSelection,
    status: NetBirdExitNodeStatus,
    onSelect: (NetBirdExitNodeSelection) -> Unit,
    subtitle: String = "",
    peer: NetBirdPeer? = null,
) {
    val selected = selection == status.selection
    fun matches(node: NetBirdActiveExitNode) = when (selection.mode) {
        NetBirdExitNodeNetwork -> node.networkID == selection.networkID
        NetBirdExitNodePeer -> node.publicKey == selection.publicKey
        else -> false
    }
    val active = buildList {
        if (status.hasIPv4 && matches(status.iPv4)) add(stringResource(R.string.endpoint_ipv4))
        if (status.hasIPv6 && matches(status.iPv6)) add(stringResource(R.string.endpoint_ipv6))
    }
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onSelect(selection) }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (peer != null) NetBirdConnectionIndicator(peer)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle.isNotEmpty()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (active.isNotEmpty()) {
                Text(
                    "${stringResource(R.string.tailscale_active)} (${active.joinToString(", ")})",
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalStatusColors.current.good,
                )
            }
            if (selected && status.error.isNotEmpty()) {
                Text(status.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
        if (selected) {
            Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
    }
}
