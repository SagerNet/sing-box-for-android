package io.nekohasekai.sfa.xposed.hooks.hidevpnapp

import android.content.ContentResolver
import android.content.pm.ProviderInfo
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Process
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import io.nekohasekai.sfa.xposed.HookErrorStore
import io.nekohasekai.sfa.xposed.PrivilegeSettingsStore
import io.nekohasekai.sfa.xposed.VpnAppStore

internal class UriPermissionScope(private val classLoader: ClassLoader) : XC_MethodHook() {
    private companion object {
        private const val SOURCE = "UriPermissionScope"
        private const val PER_USER_RANGE = 100000
    }

    private class Access(val callingUid: Int, val userId: Int, val packages: List<String>)

    private class Frame(val param: MethodHookParam, val access: Access?, val previous: Frame?)

    private val current = ThreadLocal<Frame>()
    private val grants by lazy {
        val services = XposedHelpers.findClass("com.android.server.LocalServices", classLoader)
        val type = XposedHelpers.findClass("com.android.server.uri.UriGrantsManagerInternal", classLoader)
        XposedHelpers.callStaticMethod(services, "getService", type)
    }

    fun install(hooked: MutableList<String>) {
        val int = Int::class.javaPrimitiveType!!
        val sdk = Build.VERSION.SDK_INT
        if (sdk >= Build.VERSION_CODES.S) {
            hook(hooked, "am.ActivityManagerService", "checkUriPermission", Uri::class.java, int, int, int, int, IBinder::class.java)
        }
        when {
            sdk >= Build.VERSION_CODES.TIRAMISU ->
                hook(hooked, "pm.ComputerEngine", "resolveContentProvider", String::class.java, Long::class.javaPrimitiveType!!, int, int)
            sdk >= Build.VERSION_CODES.S ->
                hook(hooked, "pm.PackageManagerService", "resolveContentProviderInternal", String::class.java, int, int, int)
            else ->
                hook(hooked, "pm.PackageManagerService", "resolveContentProviderInternal", String::class.java, int, int)
        }
    }

    private fun hook(hooked: MutableList<String>, owner: String, name: String, vararg types: Class<*>) {
        try {
            XposedHelpers.findAndHookMethod("com.android.server.$owner", classLoader, name, *types, this)
            hooked.add("${owner.substringAfterLast('.')}.$name")
        } catch (e: Throwable) {
            HookErrorStore.w(SOURCE, "Skip $owner.$name: ${e.message}", e)
        }
    }

    override fun beforeHookedMethod(param: MethodHookParam) {
        val previous = current.get()
        val access = try {
            if (param.method.name == "checkUriPermission") {
                checkPermission(param.args)
            } else {
                resolveProvider(param.args)
            }
        } catch (e: Throwable) {
            HookErrorStore.e(SOURCE, "Failed to check URI access", e)
            null
        }
        if (access != null || previous != null) {
            current.set(Frame(param, access, previous))
        }
    }

    override fun afterHookedMethod(param: MethodHookParam) {
        val frame = current.get() ?: return
        if (frame.param !== param) return
        if (frame.previous == null) current.remove() else current.set(frame.previous)
    }

    fun allows(callingUid: Int, targetPackage: String, userId: Int): Boolean {
        val access = current.get()?.access ?: return false
        return access.callingUid == callingUid && access.userId == userId && targetPackage in access.packages
    }

    private fun checkPermission(args: Array<Any?>): Access? {
        val callingUid = Binder.getCallingUid()
        val targetUid = args[2] as Int
        if (callingUid == targetUid || !Process.isApplicationUid(targetUid) ||
            callingUid < Process.FIRST_APPLICATION_UID ||
            !PrivilegeSettingsStore.shouldHideUid(callingUid)
        ) {
            return null
        }
        val uri = args[0] as? Uri ?: return null
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
        val authority = uri.authority ?: return null
        val provider = VpnAppStore.resolveContentProvider(authority, args[4] as Int) ?: return null
        if (provider.applicationInfo.uid != callingUid) return null
        return Access(callingUid, targetUid / PER_USER_RANGE, VpnAppStore.getPackagesForUid(targetUid))
    }

    private fun resolveProvider(args: Array<Any?>): Access? {
        val callingUid = args.getOrNull(3) as? Int ?: Binder.getCallingUid()
        if (callingUid < Process.FIRST_APPLICATION_UID || !PrivilegeSettingsStore.shouldHideUid(callingUid)) return null
        val name = args[0] as? String ?: return null
        val separator = name.lastIndexOf('@')
        val userId = if (separator < 0) args[2] as Int else name.substring(0, separator).toIntOrNull() ?: return null
        val authority = name.substring(separator + 1)
        val info = ProviderInfo().apply { this.authority = authority }
        if (XposedHelpers.callMethod(grants, "checkAuthorityGrants", callingUid, info, userId, true) != true) return null
        val provider = VpnAppStore.resolveContentProvider(authority, userId) ?: return null
        return Access(callingUid, userId, listOf(provider.packageName))
    }
}
