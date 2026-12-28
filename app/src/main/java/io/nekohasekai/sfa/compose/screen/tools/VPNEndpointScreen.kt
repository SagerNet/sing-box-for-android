package io.nekohasekai.sfa.compose.screen.tools

import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import io.nekohasekai.libbox.VPNEndpointStatus
import io.nekohasekai.libbox.VPNTunnelInfo
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.compose.theme.LocalStatusColors
import io.nekohasekai.sfa.compose.topbar.LocalScaffoldPadding
import io.nekohasekai.sfa.compose.topbar.OverrideTopBar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VPNEndpointScreen(navController: NavController, viewModel: VPNStatusViewModel, endpointTag: String) {
    val state by viewModel.uiState.collectAsState()
    val endpoint = state.endpoints.firstOrNull { it.endpointTag == endpointTag }
    if (endpoint == null) {
        LaunchedEffect(Unit) { navController.navigateUp() }
        return
    }

    OverrideTopBar {
        TopAppBar(
            title = { Text(state.title(endpoint)) },
            navigationIcon = {
                IconButton(onClick = { navController.navigateUp() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.content_description_back))
                }
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .verticalScroll(rememberScrollState())
            .padding(LocalScaffoldPadding.current)
            .padding(vertical = 8.dp),
    ) {
        if (endpoint.endpointType == "netbird") {
            NetBirdEndpointContent(navController, viewModel(), viewModel, endpoint)
        } else {
            VPNSection(R.string.endpoint_status) {
                VPNSectionContent {
                    VPNStatusRows(endpoint)
                    if (endpoint.hasTunnelInfo) TunnelInfo(endpoint.tunnelInfo)
                }
            }
            VPNAuthentication(viewModel, endpoint)
        }
        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
internal fun VPNSection(@StringRes title: Int, content: @Composable ColumnScope.() -> Unit) {
    Text(
        text = stringResource(title),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp),
    )
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        content = content,
    )
}

@Composable
internal fun VPNSectionContent(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun TunnelInfo(info: VPNTunnelInfo) {
    EndpointInfoRow(info.server, R.string.endpoint_server)
    EndpointInfoRow(info.flavor, R.string.endpoint_flavor)
    EndpointInfoRow(info.transport, R.string.endpoint_transport)
    EndpointInfoRow(info.network, R.string.endpoint_network)
    EndpointInfoRow(info.cipher, R.string.endpoint_cipher)
    EndpointInfoRow(info.authMethod, R.string.endpoint_authentication)
    EndpointInfoRow(info.localAddress, R.string.endpoint_local_address)
    EndpointInfoRow(info.remoteAddress, R.string.endpoint_remote_address)
    EndpointInfoRow(info.iPv4.joinToString(", "), R.string.endpoint_ipv4)
    EndpointInfoRow(info.iPv6.joinToString(", "), R.string.endpoint_ipv6)
    EndpointInfoRow(info.dns.joinToString(", "), R.string.endpoint_dns)
    if (info.mtu > 0) EndpointInfoRow(info.mtu.toString(), R.string.endpoint_mtu)
    if (info.connectedSince > 0) {
        val connectedText = DateUtils.getRelativeTimeSpanString(
            info.connectedSince * 1000,
            System.currentTimeMillis(),
            DateUtils.MINUTE_IN_MILLIS,
            0,
        ).toString()
        EndpointInfoRow(connectedText, R.string.endpoint_connected)
    }
}

@Composable
internal fun VPNStatusRows(endpoint: VPNEndpointStatus) {
    val color = stateColor(endpoint.state)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.endpoint_state),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 16.dp),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(color),
            )
            Text(
                endpoint.stateText,
                style = MaterialTheme.typography.bodyMedium,
                color = color,
            )
        }
    }
    EndpointInfoRow(endpoint.lastError, R.string.endpoint_last_error)
}

@Composable
internal fun EndpointInfoRow(value: String, @StringRes label: Int) {
    if (value.isEmpty()) return
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(label),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 16.dp),
        )
        SelectionContainer {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.End,
            )
        }
    }
}

@Composable
private fun stateColor(state: String): Color = when (state) {
    "connected" -> LocalStatusColors.current.good
    "connecting" -> LocalStatusColors.current.medium
    "auth-pending", "error" -> LocalStatusColors.current.bad
    else -> Color.Gray
}
