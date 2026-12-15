package io.nekohasekai.sfa.update

import android.content.Context
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.libbox.checkFDroidUpdate as libboxCheckFDroidUpdate

fun checkFDroidUpdate(context: Context): UpdateInfo? {
    val packageName = context.packageName

    @Suppress("DEPRECATION")
    val versionCode = context.packageManager.getPackageInfo(packageName, 0).versionCode
    val result = libboxCheckFDroidUpdate(
        Settings.fdroidMirror.url,
        packageName,
        versionCode,
        context.cacheDir.absolutePath,
    )
    if (result.versionCode == 0) return null
    return UpdateInfo(
        versionCode = result.versionCode,
        versionName = result.versionName,
        downloadUrl = result.downloadURL,
        releaseUrl = "https://f-droid.org/packages/$packageName/",
        releaseNotes = null,
        isPrerelease = false,
        fileSize = result.fileSize,
    )
}
