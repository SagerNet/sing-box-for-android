package io.nekohasekai.sfa.compose.screen.tools

import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import io.nekohasekai.libbox.formatFQDN
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.compose.base.GlobalEventBus
import io.nekohasekai.sfa.compose.base.UiEvent
import io.nekohasekai.sfa.compose.topbar.LocalScaffoldPadding
import io.nekohasekai.sfa.compose.topbar.OverrideTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun TailscalePeerScreen(
    navController: NavController,
    viewModel: TailscaleStatusViewModel,
    endpointTag: String,
    peerId: String,
) {
    val state by viewModel.uiState.collectAsState()
    val endpoint = state.endpoints.firstOrNull { it.endpointTag == endpointTag && it.backendState == "Running" }
    val peer = endpoint?.peer(peerId)
    if (peer == null) {
        LaunchedEffect(Unit) { navController.navigateUp() }
        return
    }
    val isSelf = endpoint.selfPeer?.id == peerId

    OverrideTopBar {
        TopAppBar(
            title = {
                Column {
                    Text(
                        peer.displayName,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (!isSelf) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (peer.online) Color(0xFF4CAF50) else Color.Gray,
                                    ),
                            )
                            Text(
                                if (peer.online) {
                                    stringResource(R.string.tailscale_connected)
                                } else {
                                    stringResource(R.string.tailscale_not_connected)
                                },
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
    val scope = rememberCoroutineScope()

    fun sendFiles(uris: List<Uri>, releasePermissions: () -> Unit = {}) {
        if (uris.isEmpty()) {
            releasePermissions()
            return
        }
        scope.launch {
            try {
                val files = try {
                    withContext(Dispatchers.IO) { TaildropSendManager.openURIs(uris) }
                } finally {
                    releasePermissions()
                }
                TaildropSendManager.send(endpointTag, peer.stableID, peer.displayName, files)
                navController.navigate("tools/tailscale/${Uri.encode(endpointTag)}/taildrop")
            } catch (e: Exception) {
                GlobalEventBus.emit(UiEvent.ErrorMessage(e.message ?: e.toString()))
            }
        }
    }

    val sendFilesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        sendFiles(uris)
    }
    val scaffoldPadding = LocalScaffoldPadding.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .verticalScroll(rememberScrollState())
            .padding(scaffoldPadding)
            .padding(vertical = 8.dp),
    ) {
        // Network section (self peer only): network name + reauthenticate + logout
        val networkName = endpoint.networkName
        val interactiveAuth = !endpoint.keyAuth
        if (isSelf && (networkName.isNotEmpty() || interactiveAuth)) {
            SectionHeader(stringResource(R.string.tailscale_network))
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                ),
            ) {
                Column {
                    if (networkName.isNotEmpty()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AddressRow(
                                address = networkName,
                                label = stringResource(R.string.tailscale_network),
                                copied = copiedAddress,
                                onCopy = { copiedAddress = it },
                            )
                        }
                    }
                    if (interactiveAuth && state.supportsReauthenticate) {
                        ListItem(
                            headlineContent = {
                                Text(
                                    stringResource(R.string.tailscale_reauthenticate),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            },
                            leadingContent = {
                                Icon(
                                    imageVector = Icons.Filled.Key,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            },
                            modifier = Modifier.clickable {
                                scope.launch { if (viewModel.reauthenticate(endpointTag)) navController.navigateUp() }
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        )
                    }
                    if (interactiveAuth) {
                        ListItem(
                            headlineContent = {
                                Text(
                                    stringResource(R.string.tailscale_logout),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            },
                            leadingContent = {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Logout,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            },
                            modifier = Modifier.clickable {
                                viewModel.logout(endpointTag)
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }

        // Tailscale Addresses section
        SectionHeader(stringResource(R.string.tailscale_addresses))
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
            ),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (peer.dnsName.isNotEmpty()) {
                    AddressRow(
                        address = formatFQDN(peer.dnsName),
                        label = stringResource(R.string.tailscale_magic_dns),
                        copied = copiedAddress,
                        onCopy = { copiedAddress = it },
                    )
                }
                if (peer.hostName.isNotEmpty()) {
                    AddressRow(
                        address = peer.hostName,
                        label = stringResource(R.string.tailscale_hostname),
                        copied = copiedAddress,
                        onCopy = { copiedAddress = it },
                    )
                }
                for (ip in peer.tailscaleIPs) {
                    AddressRow(
                        address = ip,
                        label = if (ip.contains(":")) {
                            stringResource(R.string.tailscale_ipv6)
                        } else {
                            stringResource(R.string.tailscale_ipv4)
                        },
                        copied = copiedAddress,
                        onCopy = { copiedAddress = it },
                    )
                }
            }
        }

        // Ping section (not for self peer)
        if (!isSelf && peer.online && peer.tailscaleIPs.isNotEmpty()) {
            val peerIP = peer.tailscaleIPs.first()
            val pingViewModel: TailscalePingViewModel = viewModel()
            val pingState by pingViewModel.uiState.collectAsState()
            DisposableEffect(pingViewModel) { onDispose { pingViewModel.stopPing() } }

            PeerPingSection(
                isRunning = pingState.isRunning,
                latencyHistory = pingState.latencyHistory,
                connection = when {
                    pingState.latencyHistory.isEmpty() -> null
                    pingState.isDirect -> PeerConnection.Direct(pingState.endpoint)
                    pingState.peerRelay.isNotEmpty() -> PeerConnection.PeerRelay(pingState.peerRelay)
                    else -> PeerConnection.DERP(pingState.derpRegionCode)
                },
                error = pingState.error,
                onToggle = {
                    if (pingState.isRunning) {
                        pingViewModel.stopPing()
                    } else {
                        pingViewModel.startPing(endpointTag, peerIP)
                    }
                },
            )
        }

        // Taildrop send zone (not for self peer)
        val canSendFiles = peer.online && peer.canReceiveFiles && endpoint.canShareFiles && !isSelf
        if (canSendFiles) {
            val activity = LocalActivity.current
            var dropTargeted by remember { mutableStateOf(false) }
            val dropTarget = remember {
                object : DragAndDropTarget {
                    override fun onEntered(event: DragAndDropEvent) {
                        dropTargeted = true
                    }

                    override fun onExited(event: DragAndDropEvent) {
                        dropTargeted = false
                    }

                    override fun onEnded(event: DragAndDropEvent) {
                        dropTargeted = false
                    }

                    override fun onDrop(event: DragAndDropEvent): Boolean {
                        dropTargeted = false
                        val dragEvent = event.toAndroidDragEvent()
                        val clipData = dragEvent.clipData ?: return false
                        val uris = (0 until clipData.itemCount).mapNotNull { clipData.getItemAt(it).uri }
                        if (uris.isEmpty()) {
                            return false
                        }
                        val permissions = activity?.let {
                            ActivityCompat.requestDragAndDropPermissions(it, dragEvent)
                        }
                        sendFiles(uris) { permissions?.release() }
                        return true
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            SectionHeader(stringResource(R.string.taildrop))
            TaildropSendZone(
                targeted = dropTargeted,
                onClick = { sendFilesLauncher.launch(arrayOf("*/*")) },
                modifier = Modifier.dragAndDropTarget(
                    shouldStartDragAndDrop = { event ->
                        event.mimeTypes().isNotEmpty()
                    },
                    target = dropTarget,
                ),
            )
        }

        // Details section
        Spacer(modifier = Modifier.height(16.dp))
        SectionHeader(stringResource(R.string.tailscale_details))
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
            ),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when {
                    peer.expired -> {
                        DetailRow(
                            label = stringResource(R.string.tailscale_key_expiry),
                            value = stringResource(R.string.tailscale_expired),
                            valueColor = MaterialTheme.colorScheme.error,
                        )
                    }
                    peer.keyExpiry > 0 -> {
                        val expiryText = DateUtils.getRelativeTimeSpanString(
                            peer.keyExpiry * 1000,
                            System.currentTimeMillis(),
                            DateUtils.MINUTE_IN_MILLIS,
                            0,
                        ).toString()
                        DetailRow(
                            label = stringResource(R.string.tailscale_key_expiry),
                            value = expiryText,
                        )
                    }
                    else -> {
                        DetailRow(
                            label = stringResource(R.string.tailscale_key_expiry),
                            value = stringResource(R.string.disabled),
                            valueColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (peer.os.isNotEmpty()) {
                    DetailRow(
                        label = stringResource(R.string.tailscale_os),
                        value = peer.os,
                    )
                }
                if (!peer.online && peer.lastSeen > 0) {
                    val lastSeenText = DateUtils.getRelativeTimeSpanString(
                        peer.lastSeen * 1000,
                        System.currentTimeMillis(),
                        DateUtils.MINUTE_IN_MILLIS,
                        0,
                    ).toString()
                    DetailRow(
                        label = stringResource(R.string.tailscale_last_seen),
                        value = lastSeenText,
                    )
                }
                if (peer.exitNode) {
                    DetailRow(
                        label = stringResource(R.string.tailscale_exit_node),
                        value = stringResource(R.string.tailscale_active),
                    )
                } else if (peer.exitNodeOption) {
                    DetailRow(
                        label = stringResource(R.string.tailscale_exit_node),
                        value = stringResource(R.string.tailscale_available),
                    )
                }
                if (peer.shareeNode) {
                    DetailRow(
                        label = stringResource(R.string.tailscale_shared_in),
                        value = stringResource(R.string.tailscale_yes),
                    )
                }
                if (peer.sshHostKeys.isNotEmpty()) {
                    if (!peer.online || isSelf || peer.tailscaleIPs.isEmpty()) {
                        DetailRow(
                            label = stringResource(R.string.tailscale_ssh),
                            value = stringResource(R.string.tailscale_available),
                        )
                    }
                }
            }
        }

        if (endpoint.canSSH(peer)) {
            Spacer(modifier = Modifier.height(16.dp))
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                ),
            ) {
                ListItem(
                    headlineContent = {
                        Text(
                            stringResource(R.string.tailscale_ssh_connect),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    },
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Default.Terminal,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                    trailingContent = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            navController.navigate(
                                "tools/tailscale/${Uri.encode(endpointTag)}/peer/${Uri.encode(peerId)}/ssh",
                            )
                        },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }

    LaunchedEffect(copiedAddress) {
        if (copiedAddress != null) {
            delay(2000)
            copiedAddress = null
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp),
    )
}

@Composable
private fun TaildropSendZone(
    targeted: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val color = if (targeted) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (targeted) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                },
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Default.UploadFile,
            contentDescription = null,
            tint = color,
        )
        Text(
            text = stringResource(R.string.taildrop_drop_zone),
            style = MaterialTheme.typography.bodyMedium,
            color = color,
            textAlign = TextAlign.Center,
        )
    }
}
