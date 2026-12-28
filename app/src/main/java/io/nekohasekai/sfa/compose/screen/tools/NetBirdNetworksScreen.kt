package io.nekohasekai.sfa.compose.screen.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.compose.theme.LocalStatusColors
import io.nekohasekai.sfa.compose.topbar.LocalScaffoldPadding
import io.nekohasekai.sfa.compose.topbar.OverrideTopBar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetBirdNetworksScreen(navController: NavController, viewModel: NetBirdStatusViewModel) {
    OverrideTopBar {
        TopAppBar(
            title = { Text(stringResource(R.string.netbird_networks)) },
            navigationIcon = {
                IconButton(onClick = { navController.navigateUp() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.content_description_back))
                }
            },
        )
    }
    val state by viewModel.uiState.collectAsState()
    val networks = state.endpoint?.networks.orEmpty()
    if (networks.isEmpty()) {
        if (state.endpoint != null || state.subscriptionError != null) LaunchedEffect(Unit) { navController.navigateUp() }
        return
    }
    LazyColumn(Modifier.fillMaxSize().padding(LocalScaffoldPadding.current)) {
        items(networks, key = { it.id }) { network ->
            val enabled = state.isEnabled(network)
            val routes = network.routes.flatMap { if (it.prefix.isEmpty()) it.domains else listOf(it.prefix) }
            val active = network.routes.any { it.activePeer.isNotEmpty() }
            ListItem(
                headlineContent = { Text(network.id) },
                supportingContent = { Text(routes.joinToString(", ")) },
                leadingContent = {
                    Box(Modifier.size(8.dp).background(if (active) LocalStatusColors.current.good else Color.Gray, CircleShape))
                },
                trailingContent = { Switch(checked = enabled, onCheckedChange = null) },
                modifier = Modifier.toggleable(value = enabled, role = Role.Switch) {
                    viewModel.setNetwork(network.id, it)
                },
            )
        }
    }
}
