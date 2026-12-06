package io.nekohasekai.sfa.vendor

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import io.nekohasekai.sfa.Application
import io.nekohasekai.sfa.BuildConfig
import io.nekohasekai.sfa.bg.RootClient
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.utils.HookStatusClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking

object PackageQueryManager {
    private const val TAG = "PackageQueryManager"
    private const val SNAPSHOT_RELOAD_INTERVAL = 10_000L
    private const val PER_USER_UID_RANGE = 100_000

    val strategy: PackageQueryStrategy
        get() = when {
            HookStatusClient.status.value?.active == true -> PackageQueryStrategy.ForcedRoot
            BuildConfig.FLAVOR == "play" -> PackageQueryStrategy.UserSelected(queryMode.value)
            else -> PackageQueryStrategy.Direct
        }

    val showModeSelector: Boolean
        get() = strategy is PackageQueryStrategy.UserSelected

    private val _queryMode = MutableStateFlow(Settings.perAppProxyPackageQueryMode)
    val queryMode: StateFlow<String> = _queryMode

    val shizukuInstalled: StateFlow<Boolean> get() = ShizukuPackageManager.shizukuInstalled
    val shizukuBinderReady: StateFlow<Boolean> get() = ShizukuPackageManager.binderReady
    val shizukuPermissionGranted: StateFlow<Boolean> get() = ShizukuPackageManager.permissionGranted
    val rootAvailable: StateFlow<Boolean?> get() = RootClient.rootAvailable

    fun isShizukuAvailable(): Boolean = ShizukuPackageManager.isAvailable() && ShizukuPackageManager.checkPermission()

    fun registerListeners() {
        if (BuildConfig.FLAVOR == "play") {
            ShizukuPackageManager.registerListeners()
        }
    }

    fun requestShizukuPermission() {
        ShizukuPackageManager.requestPermission()
    }

    fun refreshShizukuState() {
        ShizukuPackageManager.refresh()
    }

    suspend fun checkRootAvailable(): Boolean = RootClient.checkRootAvailable()

    fun setQueryMode(mode: String) {
        _queryMode.value = mode
        invalidateCache()
    }

    suspend fun getInstalledPackages(flags: Int): List<PackageInfo> = when (val s = strategy) {
        is PackageQueryStrategy.ForcedRoot -> {
            HookStatusClient.getInstalledPackages(Application.application, flags.toLong(), myUserId())
                ?: RootClient.getInstalledPackages(flags)
        }
        is PackageQueryStrategy.UserSelected -> when (s.mode) {
            Settings.PACKAGE_QUERY_MODE_ROOT -> RootClient.getInstalledPackages(flags)
            else -> ShizukuPackageManager.getInstalledPackages(flags)
        }
        is PackageQueryStrategy.Direct -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Application.packageManager.getInstalledPackages(
                PackageManager.PackageInfoFlags.of(flags.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            Application.packageManager.getInstalledPackages(flags)
        }
    }

    private class PackageSnapshot(packages: List<PackageInfo>) {
        val applications: Map<String, ApplicationInfo> = packages
            .mapNotNull { info -> info.applicationInfo?.let { info.packageName to it } }
            .toMap()
        val packagesByUid: Map<Int, List<String>> = applications.values
            .groupBy({ it.uid }, { it.packageName })
    }

    private val snapshotLock = Any()

    @Volatile
    private var snapshot: PackageSnapshot? = null

    @Volatile
    private var snapshotLoadedAt = 0L

    fun invalidateCache() {
        snapshotLoadedAt = 0L
        snapshot = null
    }

    fun getPackagesForUid(uid: Int): List<String> {
        val strategy = strategy
        Application.packageManager.getPackagesForUid(uid)?.let { return it.toList() }
        if (strategy is PackageQueryStrategy.Direct) return emptyList()
        querySnapshot(strategy, false)?.packagesByUid?.get(uid)?.let { return it }
        val appId = uid % PER_USER_UID_RANGE
        if (appId < Process.FIRST_APPLICATION_UID || appId > Process.LAST_APPLICATION_UID) return emptyList()
        return querySnapshot(strategy, true)?.packagesByUid?.get(uid).orEmpty()
    }

    fun getApplicationInfo(packageName: String): ApplicationInfo? {
        val strategy = strategy
        try {
            return Application.packageManager.getApplicationInfo(packageName, 0)
        } catch (_: PackageManager.NameNotFoundException) {
        }
        if (strategy is PackageQueryStrategy.Direct) return null
        querySnapshot(strategy, false)?.applications?.get(packageName)?.let { return it }
        return querySnapshot(strategy, true)?.applications?.get(packageName)
    }

    private fun querySnapshot(strategy: PackageQueryStrategy, reload: Boolean): PackageSnapshot? {
        val current = snapshot
        if (current != null && !reload) return current
        if (!isSnapshotSourceReady(strategy)) return current
        synchronized(snapshotLock) {
            val latest = snapshot
            if (latest != null && latest !== current) return latest
            val loadedAt = snapshotLoadedAt
            val now = SystemClock.elapsedRealtime()
            if (loadedAt != 0L && now - loadedAt < SNAPSHOT_RELOAD_INTERVAL) return latest
            snapshotLoadedAt = now
            val packages = try {
                loadSnapshotPackages(strategy)
            } catch (e: Exception) {
                Log.w(TAG, "load package snapshot", e)
                null
            } ?: return latest
            return PackageSnapshot(packages).also { snapshot = it }
        }
    }

    private fun isSnapshotSourceReady(strategy: PackageQueryStrategy): Boolean = when (strategy) {
        is PackageQueryStrategy.ForcedRoot -> true
        is PackageQueryStrategy.UserSelected -> when (strategy.mode) {
            Settings.PACKAGE_QUERY_MODE_ROOT -> RootClient.rootGranted
            else -> isShizukuAvailable()
        }
        is PackageQueryStrategy.Direct -> false
    }

    private fun loadSnapshotPackages(strategy: PackageQueryStrategy): List<PackageInfo>? = when (strategy) {
        is PackageQueryStrategy.ForcedRoot ->
            HookStatusClient.getInstalledPackages(Application.application, 0, myUserId())
                ?: if (RootClient.rootGranted) runBlocking { RootClient.getInstalledPackages(0) } else null
        is PackageQueryStrategy.UserSelected -> when (strategy.mode) {
            Settings.PACKAGE_QUERY_MODE_ROOT ->
                if (RootClient.rootGranted) runBlocking { RootClient.getInstalledPackages(0) } else null
            else -> runBlocking { ShizukuPackageManager.getInstalledPackages(0) }
        }
        is PackageQueryStrategy.Direct -> null
    }

    private fun myUserId(): Int = Process.myUserHandle().hashCode()
}
