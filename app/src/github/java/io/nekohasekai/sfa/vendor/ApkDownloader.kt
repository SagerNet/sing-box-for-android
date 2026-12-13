package io.nekohasekai.sfa.vendor

import io.nekohasekai.libbox.newHTTPClient
import io.nekohasekai.sfa.Application
import io.nekohasekai.sfa.update.UpdateState
import io.nekohasekai.sfa.utils.HTTPClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File

class ApkDownloader : Closeable {
    private val client = checkNotNull(newHTTPClient()).apply {
        modernTLS()
        keepAlive()
    }

    suspend fun download(url: String): File = withContext(Dispatchers.IO) {
        val cacheDir = File(Application.application.cacheDir, "updates")
        cacheDir.mkdirs()
        val apkFile = File(cacheDir, "update.apk")

        if (apkFile.exists()) apkFile.delete()

        checkNotNull(client.newRequest()).use { request ->
            request.setUserAgent(HTTPClient.userAgent)
            request.setURL(url)
            checkNotNull(request.execute()).use { response ->
                response.writeToWithProgress(apkFile.absolutePath) { progress, total ->
                    UpdateState.downloadProgress.value =
                        if (total > 0) progress.toFloat() / total.toFloat() else null
                }
            }
        }

        if (!apkFile.exists() || apkFile.length() == 0L) {
            throw Exception("Download failed: empty file")
        }

        UpdateState.saveApkPath(apkFile)
        apkFile
    }

    override fun close() {
        client.use { it.goClose() }
    }
}
