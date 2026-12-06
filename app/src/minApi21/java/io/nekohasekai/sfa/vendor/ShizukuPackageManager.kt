package io.nekohasekai.sfa.vendor

import android.content.pm.PackageInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

object ShizukuPackageManager {
    val shizukuInstalled: StateFlow<Boolean> = MutableStateFlow(false)
    val binderReady: StateFlow<Boolean> = MutableStateFlow(false)
    val permissionGranted: StateFlow<Boolean> = MutableStateFlow(false)

    fun registerListeners() {}

    fun isAvailable(): Boolean = false

    fun checkPermission(): Boolean = false

    fun requestPermission() {}

    fun refresh() {}

    suspend fun getInstalledPackages(flags: Int): List<PackageInfo> = throw UnsupportedOperationException("Shizuku requires Android 7.0 or later")
}
