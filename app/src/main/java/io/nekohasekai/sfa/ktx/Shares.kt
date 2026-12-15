package io.nekohasekai.sfa.ktx

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import io.nekohasekai.libbox.ProfileContent
import io.nekohasekai.libbox.ProfileTypeLocal
import io.nekohasekai.libbox.ProfileTypeRemote
import io.nekohasekai.libbox.encodeProfileContent
import io.nekohasekai.sfa.database.Profile
import io.nekohasekai.sfa.database.TypedProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import androidx.appcompat.R as AppCompatR

fun Profile.encodeContent(): ByteArray = encodeProfileContent(
    ProfileContent(
        name = name,
        type = when (typed.type) {
            TypedProfile.Type.Local -> ProfileTypeLocal
            TypedProfile.Type.Remote -> ProfileTypeRemote
        },
        config = File(typed.path).readText(),
        remotePath = typed.remoteURL,
        autoUpdate = typed.autoUpdate,
        autoUpdateInterval = typed.autoUpdateInterval,
        lastUpdated = typed.lastUpdated.time,
    ),
)

suspend fun Context.shareProfile(profile: Profile) {
    val encoded = profile.encodeContent()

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
