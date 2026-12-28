package io.nekohasekai.sfa.compose.screen.tools

import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.compose.LineChart
import io.nekohasekai.sfa.compose.theme.LocalStatusColors
import io.nekohasekai.sfa.ktx.clipboardText

@Composable
internal fun PeerSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp),
    )
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun PeerItem(
    name: String,
    firstIP: String?,
    indicator: @Composable () -> Unit,
    badges: List<PeerBadge>,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier.height(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            indicator()
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                name,
                style = MaterialTheme.typography.bodyLarge,
            )
            if (firstIP != null) {
                Text(
                    firstIP,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (badges.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (badge in badges) {
                        PeerBadgeView(badge)
                    }
                }
            }
        }
        Box(
            modifier = Modifier.height(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

internal data class PeerBadge(val text: String, val color: Color)

@Composable
private fun PeerBadgeView(badge: PeerBadge) {
    Text(
        text = badge.text,
        style = MaterialTheme.typography.labelSmall,
        color = Color.White,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(badge.color)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
internal fun DetailRow(label: String, value: String, valueColor: Color? = null) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 16.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            color = valueColor ?: MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
internal fun AddressRow(
    address: String,
    label: String,
    copied: String?,
    onCopy: (String) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                address,
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = {
            clipboardText = address
            onCopy(address)
        }) {
            if (copied == address) {
                Icon(
                    Icons.Default.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Icon(
                    Icons.Outlined.ContentCopy,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

internal sealed class PeerConnection(val address: String, @StringRes val title: Int, @StringRes val addressLabel: Int) {
    class Direct(endpoint: String) : PeerConnection(endpoint, R.string.tailscale_ping_direct, R.string.tailscale_ping_endpoint)
    class Relay(server: String) : PeerConnection(server, R.string.netbird_relayed, R.string.netbird_relay_server)
    class PeerRelay(address: String) : PeerConnection(address, R.string.tailscale_ping_peer_relay, R.string.tailscale_ping_peer_relay_address)
    class DERP(region: String) : PeerConnection(region, R.string.tailscale_ping_derp, R.string.tailscale_ping_derp_region)
}

@Composable
internal fun PeerPingSection(
    isRunning: Boolean,
    latencyHistory: List<Float>,
    connection: PeerConnection?,
    error: String,
    onToggle: () -> Unit,
) {
    Spacer(modifier = Modifier.height(16.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.tailscale_ping),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Surface(
            onClick = onToggle,
            shape = RoundedCornerShape(12.dp),
            color = if (isSystemInDarkTheme()) {
                lerp(
                    MaterialTheme.colorScheme.surfaceContainerHighest,
                    MaterialTheme.colorScheme.surfaceContainerHigh,
                    0.5f,
                )
            } else {
                MaterialTheme.colorScheme.surfaceDim
            },
            modifier = Modifier.size(width = 44.dp, height = 32.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (isRunning) Icons.Default.Stop else Icons.Default.PlayArrow,
                    contentDescription = if (isRunning) {
                        stringResource(R.string.tailscale_ping_stop)
                    } else {
                        stringResource(R.string.tailscale_ping_start)
                    },
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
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
        ) {
            if (connection != null) {
                val isDirect = connection is PeerConnection.Direct
                val color = when (connection) {
                    is PeerConnection.Direct -> LocalStatusColors.current.good
                    is PeerConnection.PeerRelay -> LocalStatusColors.current.info
                    else -> LocalStatusColors.current.medium
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (isDirect) "\u2192 " else "\u21BB ", color = color)
                    Text(stringResource(connection.title), color = color, modifier = Modifier.weight(1f))
                    latencyHistory.lastOrNull()?.let { latency ->
                        Text(
                            text = "${latency.toInt()} ms",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                if (connection.address.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    DetailRow(stringResource(connection.addressLabel), connection.address)
                }
                if (isRunning && latencyHistory.size > 1) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LineChart(
                            data = latencyHistory,
                            lineColor = if (isDirect) {
                                LocalStatusColors.current.good
                            } else {
                                LocalStatusColors.current.info
                            },
                            animate = false,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        val maxMs = (latencyHistory.max() * 1.2f).toInt().coerceAtLeast(1)
                        Column(
                            modifier = Modifier.height(80.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            for (value in listOf(maxMs, maxMs * 2 / 3, maxMs / 3, 0)) {
                                Text(
                                    text = "${value}ms",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            if (error.isNotEmpty()) {
                if (connection != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                }
                Text(
                    text = error,
                    color = MaterialTheme.colorScheme.error,
                )
            } else if (isRunning && connection == null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.tailscale_ping_connecting),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (connection == null) {
                Text(
                    text = stringResource(R.string.tailscale_ping_no_data),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
