package io.nekohasekai.sfa.ktx

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import io.nekohasekai.libbox.ProfileTypeLocal
import io.nekohasekai.libbox.ProfileTypeRemote
import io.nekohasekai.libbox.newProfileContent
import io.nekohasekai.sfa.database.Profile
import io.nekohasekai.sfa.database.TypedProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import androidx.appcompat.R as AppCompatR

suspend fun Context.shareProfile(profile: Profile) {
    val encoded = newProfileContent().use { content ->
        content.name = profile.name
        when (profile.typed.type) {
            TypedProfile.Type.Local -> {
                content.type = ProfileTypeLocal
            }

            TypedProfile.Type.Remote -> {
                content.type = ProfileTypeRemote
            }
        }
        content.config = File(profile.typed.path).readText()
        content.remotePath = profile.typed.remoteURL
        content.autoUpdate = profile.typed.autoUpdate
        content.autoUpdateInterval = profile.typed.autoUpdateInterval
        content.lastUpdated = profile.typed.lastUpdated.time
        content.encode()
    }

    val configDirectory = File(cacheDir, "share").also { it.mkdirs() }
    val profileFile = File(configDirectory, "${profile.name}.bpf")
    profileFile.writeBytes(encoded)
    val uri = FileProvider.getUriForFile(this, "$packageName.cache", profileFile)
    withContext(Dispatchers.Main) {
        startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("application/octet-stream")
                    .setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .putExtra(Intent.EXTRA_STREAM, uri),
                getString(AppCompatR.string.abc_shareactionprovider_share_with),
            ),
        )
    }
}

suspend fun Context.shareProfileAsJson(profile: Profile) {
    val configDirectory = File(cacheDir, "share").also { it.mkdirs() }
    val jsonFile = File(configDirectory, "${profile.name}.json")
    jsonFile.writeText(File(profile.typed.path).readText())
    val uri = FileProvider.getUriForFile(this, "$packageName.cache", jsonFile)
    withContext(Dispatchers.Main) {
        startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("application/json")
                    .setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .putExtra(Intent.EXTRA_STREAM, uri),
                getString(AppCompatR.string.abc_shareactionprovider_share_with),
            ),
        )
    }
}
