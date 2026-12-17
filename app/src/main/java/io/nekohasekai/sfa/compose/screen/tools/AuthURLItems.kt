package io.nekohasekai.sfa.compose.screen.tools

import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.nekohasekai.libbox.VPNAuthLinks
import io.nekohasekai.libbox.VPNAuthURL
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.compose.base.GlobalEventBus
import io.nekohasekai.sfa.compose.base.UiEvent
import io.nekohasekai.sfa.compose.component.qr.QRCodeDialog
import io.nekohasekai.sfa.compose.util.QRCodeGenerator
import io.nekohasekai.sfa.ktx.clipboardText
import io.nekohasekai.sfa.utils.RemoteControlManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
internal fun VPNAuthLinkItems(links: VPNAuthLinks, requestDeviceCode: suspend () -> Unit) {
    for (link in links.urls) {
        key(link) { AuthURLItems(link) }
    }
    if (links.canRequestDeviceCode) {
        val scope = rememberCoroutineScope()
        var requesting by remember { mutableStateOf(false) }
        AuthAction(R.string.endpoint_request_device_code, Icons.Default.Pin, requesting) {
            requesting = true
            scope.launch {
                requestDeviceCode()
                requesting = false
            }
        }
    }
}

@Composable
internal fun AuthURLItems(link: VPNAuthURL) {
    val expiry = if (link.deadline > 0) {
        val expiresAt = link.deadline * 1000
        val expired by produceState(expiresAt <= System.currentTimeMillis(), expiresAt) {
            delay(expiresAt - System.currentTimeMillis())
            value = true
        }
        if (expired) {
            VPNSectionContent { Text(stringResource(R.string.tailscale_expired)) }
            return
        }
        val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(expiresAt))
        stringResource(R.string.tailscale_expires_relative, date)
    } else {
        null
    }
    if (link.code.isNotEmpty()) {
        ListItem(
            overlineContent = { Text(stringResource(R.string.endpoint_auth_code)) },
            headlineContent = { Text(link.code, fontFamily = FontFamily.Monospace) },
            trailingContent = { AuthCopyButton(link.code) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
    if (link.local) {
        val remoteServer by RemoteControlManager.remoteServer.collectAsState()
        val hint = stringResource(R.string.endpoint_local_login)
        if (remoteServer == null) {
            AuthURLLink(link.url, R.string.endpoint_open_auth_url, expiry ?: hint)
        } else {
            ListItem(
                headlineContent = { Text(hint) },
                supportingContent = expiry?.let { { Text(it) } },
                trailingContent = { AuthCopyButton(link.url) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }
        return
    }
    if (link.code.isNotEmpty()) {
        AuthURLLink(link.url, R.string.endpoint_open_verification_page, expiry)
        VPNSectionContent {
            Image(
                bitmap = QRCodeGenerator.rememberBitmap(link.url).asImageBitmap(),
                contentDescription = stringResource(R.string.content_description_qr_code),
                modifier = Modifier.fillMaxWidth().height(300.dp),
            )
        }
    } else {
        AuthURLLink(link.url, R.string.endpoint_open_auth_url, expiry)
        var showQRCode by remember(link.url) { mutableStateOf(false) }
        AuthAction(R.string.endpoint_open_auth_url_qr_code, Icons.Default.QrCode2) { showQRCode = true }
        if (showQRCode) {
            QRCodeDialog(
                bitmap = QRCodeGenerator.rememberBitmap(link.url),
                onDismiss = { showQRCode = false },
            )
        }
    }
}

@Composable
private fun AuthAction(@StringRes title: Int, icon: ImageVector, busy: Boolean = false, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        leadingContent = {
            if (busy) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            } else {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
        },
        modifier = Modifier.clickable(enabled = !busy, onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@Composable
private fun AuthURLLink(url: String, @StringRes title: Int, description: String?) {
    val context = LocalContext.current
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        supportingContent = description?.let { { Text(it) } },
        leadingContent = {
            Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        },
        trailingContent = { AuthCopyButton(url) },
        modifier = Modifier.clickable {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (e: Exception) {
                GlobalEventBus.tryEmit(UiEvent.ErrorMessage(e.message ?: e.toString()))
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@Composable
private fun AuthCopyButton(value: String) {
    IconButton(onClick = { clipboardText = value }) {
        Icon(
            Icons.Outlined.ContentCopy,
            contentDescription = stringResource(R.string.per_app_proxy_action_copy),
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}
