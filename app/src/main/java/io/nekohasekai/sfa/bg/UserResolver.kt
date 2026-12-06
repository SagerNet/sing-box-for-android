package io.nekohasekai.sfa.bg

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Process
import io.nekohasekai.sfa.BuildConfig
import java.io.File

data class ResolvedUser(
    val packageName: String,
    val uid: Int,
    val gid: Int,
    val homeDir: String,
)

object UserResolver {

    const val TERMUX_PACKAGE = "com.termux"
    const val TERMUX_PREFIX = "/data/data/com.termux/files/usr"
    const val TERMUX_HOME = "/data/data/com.termux/files/home"

    fun resolve(username: String, getApplicationInfo: (String) -> ApplicationInfo?): ResolvedUser = when (username) {
        "root" -> ResolvedUser("root", Process.ROOT_UID, Process.ROOT_UID, "/")
        "shell" -> ResolvedUser("shell", Process.SHELL_UID, Process.SHELL_UID, "/data/local")
        "termux" -> resolvePackage(TERMUX_PACKAGE, getApplicationInfo)
        "sing-box" -> resolvePackage(BuildConfig.APPLICATION_ID, getApplicationInfo)
        else -> resolvePackage(username, getApplicationInfo)
    }

    private fun resolvePackage(packageName: String, getApplicationInfo: (String) -> ApplicationInfo?): ResolvedUser {
        val appInfo = getApplicationInfo(packageName) ?: throw PackageManager.NameNotFoundException(packageName)
        val homeDir = when (packageName) {
            TERMUX_PACKAGE -> TERMUX_HOME
            else -> appInfo.dataDir
        }
        return ResolvedUser(packageName, appInfo.uid, appInfo.uid, homeDir)
    }

    fun findShell(resolved: ResolvedUser): String {
        if (resolved.packageName == TERMUX_PACKAGE) {
            return findTermuxShell(
                File(TERMUX_PREFIX),
                resolved.homeDir,
            )
        }
        return "/system/bin/sh"
    }

    fun findTermuxShell(prefix: File, homeDir: String): String {
        val dotTermuxShell = File(homeDir, ".termux/shell")
        if (dotTermuxShell.canExecute()) {
            return dotTermuxShell.canonicalPath
        }
        val binDir = File(prefix, "bin")
        for (name in arrayOf("bash", "zsh", "fish", "sh")) {
            val candidate = File(binDir, name)
            if (candidate.canExecute()) return candidate.absolutePath
        }
        return "/system/bin/sh"
    }
}
