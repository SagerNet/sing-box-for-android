package io.nekohasekai.sfa.compose.screen.tools

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import io.nekohasekai.libbox.CommandClient
import io.nekohasekai.libbox.TaildropOutgoingFile
import io.nekohasekai.libbox.TaildropSendHandler
import io.nekohasekai.libbox.TaildropSendOptions
import io.nekohasekai.sfa.Application
import io.nekohasekai.sfa.bg.TaildropSendService
import io.nekohasekai.sfa.utils.CommandTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream

class TaildropSendFile(
    val name: String,
    val size: Long,
    private val input: InputStream,
) {
    fun readChunk(maxBytes: Int): ByteArray {
        val buffer = ByteArray(maxBytes)
        val count = input.read(buffer)
        return when {
            count < 0 -> ByteArray(0)
            count == maxBytes -> buffer
            else -> buffer.copyOf(count)
        }
    }

    fun close() {
        runCatching { input.close() }
    }
}

data class TaildropSendFileState(
    val name: String,
    val size: Long,
    val sentBytes: Long = 0,
    val completed: Boolean = false,
)

data class TaildropSendState(
    val id: Long,
    val endpointTag: String,
    val peerName: String,
    val files: List<TaildropSendFileState>,
    val finished: Boolean = false,
    val errorMessage: String? = null,
)

object TaildropSendManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _sessions = MutableStateFlow<List<TaildropSendState>>(emptyList())
    val sessions: StateFlow<List<TaildropSendState>> = _sessions.asStateFlow()

    private val access = Any()
    private var nextID = 0L
    private val jobs = mutableMapOf<Long, Job>()

    fun openURIs(uris: List<Uri>): List<TaildropSendFile> {
        val files = mutableListOf<TaildropSendFile>()
        try {
            for (uri in uris) {
                if (uri.scheme != ContentResolver.SCHEME_CONTENT) {
                    throw FileNotFoundException("unsupported share source: $uri")
                }
                val resolver = Application.application.contentResolver
                val name = displayName(resolver, uri)
                val descriptor = resolver.openFileDescriptor(uri, "r")
                    ?: throw FileNotFoundException(uri.toString())
                files.add(TaildropSendFile(name, descriptor.statSize, ParcelFileDescriptor.AutoCloseInputStream(descriptor)))
            }
        } catch (e: Exception) {
            for (file in files) {
                file.close()
            }
            throw e
        }
        return files
    }

    fun createTextFile(name: String, text: String): TaildropSendFile {
        val bytes = text.encodeToByteArray()
        return TaildropSendFile(name, bytes.size.toLong(), ByteArrayInputStream(bytes))
    }

    fun send(endpointTag: String, peerStableID: String, peerName: String, files: List<TaildropSendFile>): Long {
        if (files.isEmpty()) return -1L
        val id: Long
        val job: Job
        synchronized(access) {
            id = ++nextID
            job = scope.launch(start = CoroutineStart.LAZY) {
                runSession(id, endpointTag, peerStableID, files)
            }
            jobs[id] = job
        }
        job.invokeOnCompletion {
            synchronized(access) { jobs.remove(id) }
            files.forEach { it.close() }
        }
        _sessions.update { sessions ->
            sessions + TaildropSendState(
                id = id,
                endpointTag = endpointTag,
                peerName = peerName,
                files = files.map { TaildropSendFileState(name = it.name, size = it.size) },
            )
        }
        try {
            ContextCompat.startForegroundService(
                Application.application,
                Intent(Application.application, TaildropSendService::class.java),
            )
        } catch (e: Exception) {
            cancel(id)
            throw e
        }
        job.start()
        return id
    }

    fun cancel(id: Long) {
        val job = synchronized(access) { jobs.remove(id) }
        dismiss(id)
        job?.cancel()
    }

    fun cancelAll() {
        for (session in _sessions.value) {
            if (!session.finished) {
                cancel(session.id)
            }
        }
    }

    fun dismiss(id: Long) {
        _sessions.update { sessions -> sessions.filterNot { it.id == id } }
    }

    private suspend fun runSession(
        id: Long,
        endpointTag: String,
        peerStableID: String,
        files: List<TaildropSendFile>,
    ) {
        var client: CommandClient? = null
        try {
            client = CommandTarget.ownedStandaloneClient()
            val options = TaildropSendOptions(
                endpointTag = endpointTag,
                peerStableID = peerStableID,
                files = files.map { TaildropOutgoingFile(it.name, it.size) },
            )
            client.sendTaildropFiles(
                options,
                object : TaildropSendHandler {
                    override suspend fun readChunk(fileIndex: Int, maxBytes: Int): ByteArray = withContext(Dispatchers.IO) {
                        files[fileIndex].readChunk(maxBytes)
                    }

                    override fun onProgress(fileIndex: Int, sentBytes: Long) {
                        updateFile(id, fileIndex) { copy(sentBytes = sentBytes) }
                    }

                    override fun onFileCompleted(fileIndex: Int, sentBytes: Long) {
                        updateFile(id, fileIndex) { copy(size = sentBytes, sentBytes = sentBytes, completed = true) }
                    }
                },
            )
            updateSession(id) { copy(finished = true) }
        } catch (e: Exception) {
            if (e is CancellationException) {
                currentCoroutineContext().ensureActive()
            }
            updateSession(id) { copy(finished = true, errorMessage = e.message ?: e.toString()) }
        } finally {
            client?.use { runCatching { it.disconnect() } }
        }
    }

    private fun displayName(resolver: ContentResolver, uri: Uri): String {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) {
                val name = cursor.getString(0)
                if (!name.isNullOrEmpty()) return File(name).name
            }
        }
        return uri.lastPathSegment?.let { File(it).name }?.takeIf { it.isNotEmpty() } ?: "file"
    }

    private fun updateSession(id: Long, reducer: TaildropSendState.() -> TaildropSendState) {
        _sessions.update { sessions ->
            sessions.map { if (it.id == id) it.reducer() else it }
        }
    }

    private fun updateFile(
        id: Long,
        fileIndex: Int,
        reducer: TaildropSendFileState.() -> TaildropSendFileState,
    ) {
        updateSession(id) {
            if (fileIndex !in files.indices) {
                this
            } else {
                copy(
                    files = files.mapIndexed { index, file ->
                        if (index == fileIndex) file.reducer() else file
                    },
                )
            }
        }
    }
}
