package io.nekohasekai.sfa.compose.screen.tools

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.navigation.NavController
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.bg.CrashReport
import io.nekohasekai.sfa.bg.CrashReportFile
import io.nekohasekai.sfa.bg.CrashReportManager
import io.nekohasekai.sfa.compose.topbar.LocalScaffoldPadding
import io.nekohasekai.sfa.compose.topbar.OverrideTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.DateFormat

@Composable
private fun CrashReportFile.displayName(): String = when (kind) {
    CrashReportFile.Kind.METADATA -> stringResource(R.string.report_metadata)
    CrashReportFile.Kind.GO_LOG -> stringResource(R.string.crash_report_go_log)
    CrashReportFile.Kind.JVM_LOG -> stringResource(R.string.crash_report_jvm_log)
    CrashReportFile.Kind.CONFIG -> stringResource(R.string.report_configuration)
    else -> file.name
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CrashReportDetailScreen(navController: NavController, reportId: String) {
    val reports by CrashReportManager.reports.collectAsState()
    val report = reports.find { it.id == reportId }
    var files by remember { mutableStateOf<List<CrashReportFile>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var showShareDialog by remember { mutableStateOf(false) }
    var pendingZipFile by remember { mutableStateOf<File?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val saveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        val zipFile = pendingZipFile
        pendingZipFile = null
        if (uri != null && zipFile != null) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { output ->
                        zipFile.inputStream().use { input -> input.copyTo(output) }
                    }
                }
            }
        }
    }

    LaunchedEffect(report) {
        if (report != null) {
            withContext(Dispatchers.IO) {
                files = CrashReportManager.availableFiles(report)
            }
            CrashReportManager.markAsRead(report)
        }
        isLoading = false
    }

    val title = if (report != null) {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(report.date)
    } else {
        reportId
    }

    val hasConfig = report != null && CrashReportManager.hasConfigFile(report)

    fun shareReport(includeConfig: Boolean, includeLog: Boolean, useAgeEncryption: Boolean) {
        val currentReport = report ?: return
        scope.launch {
            val zipFile = CrashReportManager.createZipArchive(currentReport, includeConfig, includeLog, useAgeEncryption)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.cache", zipFile)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = if (useAgeEncryption) "application/octet-stream" else "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, null))
        }
    }

    OverrideTopBar {
        TopAppBar(
            title = { Text(title) },
            navigationIcon = {
                IconButton(onClick = { navController.navigateUp() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                }
            },
            actions = {
                if (!isLoading && files.isNotEmpty()) {
                    IconButton(onClick = { showShareDialog = true }) {
                        Icon(Icons.Default.Share, contentDescription = null)
                    }
                    IconButton(onClick = {
                        scope.launch {
                            if (report != null) {
                                CrashReportManager.delete(report)
                            }
                            navController.navigateUp()
                        }
                    }) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
        )
    }

    if (isLoading) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }
    } else if (files.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                stringResource(R.string.report_empty),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else {
        val scaffoldPadding = LocalScaffoldPadding.current

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface)
                .verticalScroll(rememberScrollState())
                .padding(scaffoldPadding)
                .padding(vertical = 8.dp),
        ) {
            Text(
                stringResource(R.string.report_section_files),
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
            ) {
                Column {
                    files.forEachIndexed { index, file ->
                        val shape = when {
                            files.size == 1 -> RoundedCornerShape(12.dp)
                            index == 0 -> RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
                            index == files.lastIndex -> RoundedCornerShape(
                                bottomStart = 12.dp,
                                bottomEnd = 12.dp,
                            )
                            else -> RoundedCornerShape(0.dp)
                        }
                        val icon = when (file.kind) {
                            CrashReportFile.Kind.METADATA, CrashReportFile.Kind.RUNTIME -> Icons.Default.DataObject
                            CrashReportFile.Kind.GO_LOG, CrashReportFile.Kind.LEAK, CrashReportFile.Kind.PROFILE -> Icons.Default.Terminal
                            CrashReportFile.Kind.JVM_LOG -> Icons.Outlined.BugReport
                            CrashReportFile.Kind.CONFIG -> Icons.Outlined.Settings
                        }
                        ListItem(
                            headlineContent = {
                                Text(
                                    file.displayName(),
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                            },
                            leadingContent = {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            },
                            modifier = Modifier
                                .clip(shape)
                                .clickable(enabled = file.kind != CrashReportFile.Kind.PROFILE) {
                                    if (file.kind == CrashReportFile.Kind.METADATA) {
                                        navController.navigate("tools/crash_report/$reportId/metadata")
                                    } else {
                                        navController.navigate("tools/crash_report/$reportId/file/${file.kind.name}")
                                    }
                                },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        )
                    }
                }
            }
        }
    }

    if (showShareDialog && report != null) {
        ReportShareDialog(
            hasConfig = hasConfig,
            hasLog = false,
            onSave = { includeConfig, includeLog, useAgeEncryption ->
                showShareDialog = false
                scope.launch {
                    pendingZipFile = CrashReportManager.createZipArchive(report, includeConfig, includeLog, useAgeEncryption)
                    saveLauncher.launch(if (useAgeEncryption) "${report.id}.zip.age" else "${report.id}.zip")
                }
            },
            onShare = { includeConfig, includeLog, useAgeEncryption ->
                showShareDialog = false
                shareReport(includeConfig, includeLog, useAgeEncryption)
            },
            onDismiss = { showShareDialog = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CrashReportMetadataScreen(navController: NavController, reportId: String) {
    val reports by CrashReportManager.reports.collectAsState()
    val report = reports.find { it.id == reportId }
    var entries by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }

    LaunchedEffect(report) {
        if (report != null) {
            withContext(Dispatchers.IO) {
                entries = loadMetadataEntries(report)
            }
        }
        isLoading = false
    }

    OverrideTopBar {
        TopAppBar(
            title = { Text(stringResource(R.string.report_metadata)) },
            navigationIcon = {
                IconButton(onClick = { navController.navigateUp() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                }
            },
        )
    }

    if (isLoading) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }
    } else if (entries.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                stringResource(R.string.report_empty),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else {
        SelectionContainer {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface)
                    .verticalScroll(rememberScrollState())
                    .padding(LocalScaffoldPadding.current)
                    .padding(vertical = 8.dp),
            ) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                ) {
                    Column {
                        entries.forEachIndexed { index, (key, value) ->
                            val shape = when {
                                entries.size == 1 -> RoundedCornerShape(12.dp)
                                index == 0 -> RoundedCornerShape(
                                    topStart = 12.dp,
                                    topEnd = 12.dp,
                                )
                                index == entries.lastIndex -> RoundedCornerShape(
                                    bottomStart = 12.dp,
                                    bottomEnd = 12.dp,
                                )
                                else -> RoundedCornerShape(0.dp)
                            }
                            ListItem(
                                headlineContent = {
                                    Text(
                                        key,
                                        style = MaterialTheme.typography.bodyLarge,
                                    )
                                },
                                supportingContent = {
                                    Text(value)
                                },
                                modifier = Modifier.clip(shape),
                                colors = ListItemDefaults.colors(
                                    containerColor = Color.Transparent,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun loadMetadataEntries(report: CrashReport): List<Pair<String, String>> {
    val metadataFile = CrashReportManager.availableFiles(report)
        .find { it.kind == CrashReportFile.Kind.METADATA } ?: return emptyList()
    val content = metadataFile.file.readText()
    val json = runCatching { JSONObject(content) }.getOrNull() ?: return emptyList()
    return json.keys().asSequence()
        .mapNotNull { key ->
            val value = json.optString(key, "")
            if (value.isNotBlank()) key to value else null
        }
        .toList()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CrashReportFileContentScreen(navController: NavController, reportId: String, fileKind: String) {
    val reports by CrashReportManager.reports.collectAsState()
    val report = reports.find { it.id == reportId }
    var file by remember { mutableStateOf<CrashReportFile?>(null) }
    var content by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(true) }

    val kind = runCatching { CrashReportFile.Kind.valueOf(fileKind) }.getOrNull()
    LaunchedEffect(report, kind) {
        if (report != null && kind != null) {
            withContext(Dispatchers.IO) {
                file = CrashReportManager.availableFiles(report).find { it.kind == kind }
                content = file?.let(CrashReportManager::loadFileContent).orEmpty()
            }
        }
        isLoading = false
    }

    OverrideTopBar {
        TopAppBar(
            title = { Text(file?.displayName() ?: fileKind) },
            navigationIcon = {
                IconButton(onClick = { navController.navigateUp() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                }
            },
        )
    }

    if (isLoading) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }
    } else if (content.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                stringResource(R.string.report_empty),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else {
        SelectionContainer {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface)
                    .verticalScroll(rememberScrollState())
                    .padding(LocalScaffoldPadding.current)
                    .padding(16.dp),
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                ) {
                    Text(
                        text = content,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                    )
                }
            }
        }
    }
}
