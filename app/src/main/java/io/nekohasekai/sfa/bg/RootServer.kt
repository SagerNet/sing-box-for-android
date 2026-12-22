package io.nekohasekai.sfa.bg

import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.RemoteCallbackList
import android.os.RemoteException
import android.util.Log
import com.topjohnwu.superuser.ipc.RootService
import io.nekohasekai.libbox.AutoRedirectHandler
import io.nekohasekai.libbox.AutoRedirectSessionRef
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.BridgeSessionRef
import io.nekohasekai.libbox.NeighborSubscription
import io.nekohasekai.libbox.NeighborUpdateListener
import io.nekohasekai.libbox.ShellSessionRef
import io.nekohasekai.libbox.newAutoRedirectService
import io.nekohasekai.libbox.newBridgeService
import io.nekohasekai.libbox.openNativePipeSession
import io.nekohasekai.libbox.openNativeShellSession
import io.nekohasekai.libbox.subscribeNeighborTable
import io.nekohasekai.sfa.BuildConfig
import io.nekohasekai.sfa.vendor.PrivilegedServiceUtils
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

class RootServer : RootService() {

    private val neighborCallbacks = RemoteCallbackList<INeighborTableCallback>()
    private var neighborSubscription: NeighborSubscription? = null

    private val hostnameByMAC = ConcurrentHashMap<String, String>()

    @Volatile
    private var lastNeighborEntries: List<Pair<String, String>>? = null

    private var tetheringCallback: Any? = null
    private var tetheringManager: Any? = null

    private val bridgeSessions = mutableSetOf<BridgeSessionBinder>()
    private val autoRedirectSessions = mutableSetOf<AutoRedirectSessionBinder>()

    private var destroyed = false

    // libsu exits the process right after onDestroy, so a session whose Start
    // is still running when the client dies must be registered before onDestroy
    // sweeps the set.
    private val autoRedirectLifecycle = Any()

    private val binder = object : IRootService.Stub() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean = marshalBinderTransaction(flags) {
            super.onTransact(code, data, reply, flags)
        }

        override fun destroy() {
            stopSelf()
        }

        override fun getInstalledPackages(flags: Int, userId: Int): ParceledListSlice<PackageInfo> {
            val allPackages = PrivilegedServiceUtils.getInstalledPackages(flags, userId)
            return ParceledListSlice(allPackages)
        }

        override fun installPackage(apk: ParcelFileDescriptor?, size: Long, userId: Int) {
            if (apk == null) throw IOException("APK file descriptor is null")
            PrivilegedServiceUtils.installPackage(apk, size, userId)
        }

        override fun exportDebugInfo(outputPath: String?): String = DebugInfoExporter.export(
            this@RootServer,
            outputPath!!,
            BuildConfig.APPLICATION_ID,
        )

        override fun registerNeighborTableCallback(callback: INeighborTableCallback?) {
            if (callback == null) return
            neighborCallbacks.register(callback)
            synchronized(neighborCallbacks) {
                if (neighborSubscription == null) {
                    try {
                        neighborSubscription =
                            subscribeNeighborTable(
                                NeighborUpdateListener { entries ->
                                    val rawList = entries.map { it.address to it.macAddress }
                                    lastNeighborEntries = rawList
                                    broadcastEnrichedEntries(rawList)
                                },
                            )
                    } catch (e: Exception) {
                        Log.e("RootServer", "subscribeNeighborTable failed", e)
                    }
                    startTetheringMonitor()
                }
            }
        }

        override fun unregisterNeighborTableCallback(callback: INeighborTableCallback?) {
            if (callback == null) return
            neighborCallbacks.unregister(callback)
            val subscription = synchronized(neighborCallbacks) {
                if (neighborCallbacks.registeredCallbackCount == 0) {
                    stopTetheringMonitor()
                    neighborSubscription.also { neighborSubscription = null }
                } else {
                    null
                }
            }
            subscription?.use { it.goClose() }
        }

        override fun openShellSession(
            user: String?,
            command: String?,
            env: Array<out String>?,
            term: String?,
            rows: Int,
            cols: Int,
        ): IRootShellSession {
            val resolved = UserResolver.resolve(user!!) { packageManager.getApplicationInfo(it, 0) }
            val shell: String
            val shellEnv: Array<String>
            val cwd: String
            if (resolved.packageName == UserResolver.TERMUX_PACKAGE) {
                val termuxPrefix = File(UserResolver.TERMUX_PREFIX)
                val actualShell = UserResolver.findTermuxShell(termuxPrefix, resolved.homeDir)
                cwd = resolved.homeDir
                shellEnv =
                    buildTermuxEnvironment(env, actualShell, cwd, termuxPrefix.absolutePath, term)
                shell = if (command.isNullOrEmpty()) {
                    val loginBin = File(termuxPrefix, "bin/login")
                    if (loginBin.canExecute()) loginBin.absolutePath else actualShell
                } else {
                    actualShell
                }
            } else if (resolved.uid == 0) {
                val termuxPrefix = File(UserResolver.TERMUX_PREFIX)
                val termuxAvailable = File(termuxPrefix, "bin").isDirectory
                if (termuxAvailable) {
                    shell = UserResolver.findTermuxShell(termuxPrefix, UserResolver.TERMUX_HOME)
                    cwd = UserResolver.TERMUX_HOME
                    shellEnv = buildTermuxEnvironment(
                        env,
                        shell,
                        cwd,
                        termuxPrefix.absolutePath,
                        term,
                    )
                } else {
                    shell = "/system/bin/sh"
                    cwd = "/data/local"
                    shellEnv = buildBasicEnvironment(env, shell, cwd, term)
                }
            } else {
                shell = UserResolver.findShell(resolved)
                cwd = resolved.homeDir
                shellEnv = buildBasicEnvironment(env, shell, cwd, term)
            }
            val args: Array<String>
            if (command.isNullOrEmpty()) {
                args = arrayOf("-" + File(shell).name)
            } else {
                args = arrayOf(File(shell).name, "-c", command)
            }
            val supplementaryGids = if (resolved.packageName == "root" || resolved.packageName == "shell") {
                intArrayOf()
            } else {
                packageManager.getPackageGids(resolved.packageName)
            }
            val argsList = args.toList()
            val envList = shellEnv.toList()
            val groupsList = supplementaryGids.toList()
            val isPipe = term.isNullOrEmpty()
            val session = checkNotNull(
                if (isPipe) {
                    openNativePipeSession(
                        shell,
                        cwd,
                        argsList,
                        envList,
                        resolved.uid,
                        resolved.gid,
                        groupsList,
                    )
                } else {
                    openNativeShellSession(
                        shell,
                        cwd,
                        argsList,
                        envList,
                        term,
                        rows,
                        cols,
                        resolved.uid,
                        resolved.gid,
                        groupsList,
                    )
                },
            )
            return RootShellSession(session)
        }

        override fun openBridge(
            bridgeName: String?,
            mtu: Int,
            inet4Port: String?,
            inet6Port: String?,
            ruleIndex: Int,
            routeTable: Int,
        ): IBridgeSession {
            val session = checkNotNull(
                newBridgeService(
                    BridgeOptions(
                        bridgeName = bridgeName ?: "",
                        mtu = mtu,
                        inet4Port = inet4Port ?: "",
                        inet6Port = inet6Port ?: "",
                        `interface` = "",
                        ruleIndex = ruleIndex,
                        routeTable = routeTable,
                    ),
                ),
            )
            val binder = BridgeSessionBinder(session)
            synchronized(bridgeSessions) {
                bridgeSessions.add(binder)
            }
            return binder
        }

        // Binder only marshals a handful of exception types; a Go error or a
        // RemoteException escaping here reaches the app as a bare failure
        // without the message, so everything is converted to IllegalStateException.
        override fun startAutoRedirect(options: ByteArray?, handler: IAutoRedirectHandler?): IAutoRedirectSession = try {
            requireNotNull(options)
            val autoRedirectHandler = handler!!
            synchronized(autoRedirectLifecycle) {
                if (destroyed) throw IllegalStateException("root service destroyed")
                startAutoRedirectLocked(options, autoRedirectHandler)
            }
        } catch (e: Exception) {
            throw IllegalStateException(e.message ?: e.toString())
        }

        private fun startAutoRedirectLocked(options: ByteArray, handler: IAutoRedirectHandler): IAutoRedirectSession {
            val session = checkNotNull(
                newAutoRedirectService(
                    options,
                    object : AutoRedirectHandler {
                        override fun writeLog(level: Int, message: String) {
                            try {
                                handler.writeLog(level, message)
                            } catch (_: RemoteException) {
                            }
                        }

                        override fun judgeFlowFileDescriptor(): Int = try {
                            val judgeFlow = handler.judgeFlow
                                ?: throw IOException("no judge flow socket")
                            judgeFlow.detachFd()
                        } catch (e: RemoteException) {
                            throw IOException(e)
                        }

                        override fun redirectListenerFileDescriptor(): Int = try {
                            val listener = handler.redirectListener
                                ?: throw IOException("no redirect listener")
                            listener.detachFd()
                        } catch (e: RemoteException) {
                            throw IOException(e)
                        }

                        override fun redirectPacketFileDescriptor(): Int = try {
                            val packet = handler.redirectPacket
                                ?: throw IOException("no redirect packet socket")
                            packet.detachFd()
                        } catch (e: RemoteException) {
                            throw IOException(e)
                        }

                        override fun routeAddressSetFileDescriptor(): Int = try {
                            val addressSet = handler.routeAddressSet
                                ?: throw IOException("no route address set")
                            addressSet.detachFd()
                        } catch (e: RemoteException) {
                            throw IOException(e)
                        }
                    },
                ),
            )
            val binder = AutoRedirectSessionBinder(session, handler.asBinder())
            synchronized(autoRedirectSessions) {
                autoRedirectSessions.add(binder)
            }
            try {
                handler.asBinder().linkToDeath(binder, 0)
            } catch (e: RemoteException) {
                binder.closeSession()
                throw e
            }
            return binder
        }

        override fun lookupSFTPServer(): String {
            val termuxPrefix = File(UserResolver.TERMUX_PREFIX)
            for (name in arrayOf("libexec/sftp-server", "lib/openssh/sftp-server")) {
                val candidate = File(termuxPrefix, name)
                if (candidate.canExecute()) return candidate.absolutePath
            }
            throw IOException("sftp-server not found, install openssh in Termux")
        }
    }

    private fun buildTermuxEnvironment(
        sshEnv: Array<out String>?,
        shell: String,
        home: String,
        prefix: String,
        term: String?,
    ): Array<String> {
        val env = parseEnvArray(sshEnv)
        env["HOME"] = home
        env["PREFIX"] = prefix
        env["PATH"] = "$prefix/bin"
        env["TMPDIR"] = "$prefix/tmp"
        env["SHELL"] = shell
        env["LANG"] = "en_US.UTF-8"
        env["COLORTERM"] = "truecolor"
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            env["LD_LIBRARY_PATH"] = "$prefix/lib"
        } else {
            env.remove("LD_LIBRARY_PATH")
        }
        val termuxExec = File("$prefix/lib/libtermux-exec.so")
        if (termuxExec.exists()) {
            env["LD_PRELOAD"] = termuxExec.absolutePath
        }
        if (!term.isNullOrEmpty()) {
            env["TERM"] = term
        }
        addAndroidSystemEnvironment(env)
        return env.map { (k, v) -> "$k=$v" }.toTypedArray()
    }

    private inner class BridgeSessionBinder(
        private val session: BridgeSessionRef,
    ) : IBridgeSession.Stub() {

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean = marshalBinderTransaction(flags) {
            super.onTransact(code, data, reply, flags)
        }

        override fun getFileDescriptor(): ParcelFileDescriptor = ParcelFileDescriptor.fromFd(session.fileDescriptor())

        override fun getName(): String = session.name()

        override fun isInet6Active(): Boolean = session.inet6Active()

        override fun setEgress(interfaceName: String?) {
            session.setEgress(interfaceName ?: "")
        }

        private var closed = false

        override fun close() {
            synchronized(this) {
                if (closed) return
                closed = true
            }
            synchronized(bridgeSessions) {
                bridgeSessions.remove(this)
            }
            session.use { it.goClose() }
        }
    }

    private inner class AutoRedirectSessionBinder(
        private val session: AutoRedirectSessionRef,
        private val handlerBinder: IBinder,
    ) : IAutoRedirectSession.Stub(),
        IBinder.DeathRecipient {

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean = marshalBinderTransaction(flags) {
            super.onTransact(code, data, reply, flags)
        }

        override fun binderDied() {
            Log.w("RootServer", "auto-redirect handler died, closing session")
            closeSession()
        }

        override fun close() {
            try {
                closeSession()
            } catch (e: Exception) {
                throw IllegalStateException(e.message ?: e.toString())
            }
            handlerBinder.unlinkToDeath(this, 0)
        }

        override fun updateRouteAddressSet() {
            try {
                session.updateRouteAddressSet()
            } catch (e: Exception) {
                throw IllegalStateException(e.message ?: e.toString())
            }
        }

        // libsu terminates the root process as soon as the last client dies,
        // so the Go-side cleanup must finish inside this call and onDestroy
        // must block on it.
        private var closed = false

        fun closeSession() {
            synchronized(this) {
                if (closed) return
                closed = true
                try {
                    session.use { it.goClose() }
                } finally {
                    synchronized(autoRedirectSessions) {
                        autoRedirectSessions.remove(this)
                    }
                }
            }
        }
    }

    private class RootShellSession(
        private val session: ShellSessionRef,
    ) : IRootShellSession.Stub() {

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean = marshalBinderTransaction(flags) {
            super.onTransact(code, data, reply, flags)
        }

        override fun getMasterFD(): ParcelFileDescriptor = ParcelFileDescriptor.fromFd(session.masterFD())

        override fun getStderrFD(): ParcelFileDescriptor? {
            val fd = session.stderrFD()
            return if (fd >= 0) ParcelFileDescriptor.fromFd(fd) else null
        }

        override fun resize(rows: Int, cols: Int) {
            session.resize(rows, cols)
        }

        override fun signal(sig: Int) {
            session.signal(sig)
        }

        override fun waitFor(): Int = session.waitExit()

        override fun close() {
            session.use { it.goClose() }
        }
    }

    private fun broadcastEnrichedEntries(rawList: List<Pair<String, String>>) {
        val list = rawList.map { (address, mac) ->
            NeighborEntry(address, mac, hostnameByMAC[mac.uppercase()] ?: "")
        }
        Log.d("RootServer", "neighborTable updated: ${list.size} entries")
        val slice = ParceledListSlice(list)
        val count = neighborCallbacks.beginBroadcast()
        try {
            repeat(count) { i ->
                try {
                    neighborCallbacks.getBroadcastItem(i).onNeighborTableUpdated(slice)
                } catch (_: Exception) {
                }
            }
        } finally {
            neighborCallbacks.finishBroadcast()
        }
    }

    // TetheringManager reflection (API 30+)

    private val classTetheredClient by lazy {
        Class.forName("android.net.TetheredClient")
    }
    private val getMacAddress by lazy {
        classTetheredClient.getDeclaredMethod("getMacAddress")
    }
    private val getAddresses by lazy {
        classTetheredClient.getDeclaredMethod("getAddresses")
    }
    private val classAddressInfo by lazy {
        Class.forName("android.net.TetheredClient\$AddressInfo")
    }
    private val getHostname by lazy {
        classAddressInfo.getDeclaredMethod("getHostname")
    }

    private fun startTetheringMonitor() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        try {
            val manager = getSystemService("tethering") ?: return
            tetheringManager = manager
            val callbackClass =
                Class.forName("android.net.TetheringManager\$TetheringEventCallback")
            val registerMethod = manager.javaClass.getMethod(
                "registerTetheringEventCallback",
                java.util.concurrent.Executor::class.java,
                callbackClass,
            )
            val proxy = Proxy.newProxyInstance(
                callbackClass.classLoader,
                arrayOf(callbackClass),
            ) { proxyObject, method, args ->
                when (method.name) {
                    "hashCode" -> System.identityHashCode(proxyObject)
                    "equals" -> proxyObject === args?.get(0)
                    "toString" ->
                        proxyObject.javaClass.name + "@" +
                            Integer.toHexString(System.identityHashCode(proxyObject))
                    "onClientsChanged" -> {
                        if (args != null) {
                            @Suppress("UNCHECKED_CAST")
                            handleClientsChanged(args[0] as Collection<*>)
                        }
                        null
                    }
                    else -> null
                }
            }
            tetheringCallback = proxy
            registerMethod.invoke(manager, Executors.newSingleThreadExecutor(), proxy)
            Log.d("RootServer", "TetheringManager monitor started")
        } catch (e: Exception) {
            Log.e("RootServer", "startTetheringMonitor failed", e)
        }
    }

    private fun stopTetheringMonitor() {
        val manager = tetheringManager ?: return
        val callback = tetheringCallback ?: return
        try {
            val callbackClass =
                Class.forName("android.net.TetheringManager\$TetheringEventCallback")
            val unregisterMethod = manager.javaClass.getMethod(
                "unregisterTetheringEventCallback",
                callbackClass,
            )
            unregisterMethod.invoke(manager, callback)
        } catch (e: Exception) {
            Log.e("RootServer", "stopTetheringMonitor failed", e)
        }
        tetheringCallback = null
        tetheringManager = null
        hostnameByMAC.clear()
    }

    private fun handleClientsChanged(clients: Collection<*>) {
        hostnameByMAC.clear()
        for (client in clients) {
            if (client == null) continue
            try {
                val mac = getMacAddress.invoke(client).toString().uppercase()

                @Suppress("UNCHECKED_CAST")
                val addresses = getAddresses.invoke(client) as List<*>
                for (info in addresses) {
                    if (info == null) continue
                    val hostname = getHostname.invoke(info) as? String
                    if (!hostname.isNullOrEmpty()) {
                        hostnameByMAC[mac] = hostname
                    }
                }
            } catch (e: Exception) {
                Log.e("RootServer", "handleClientsChanged reflection error", e)
            }
        }
        Log.d("RootServer", "tethered clients updated: ${hostnameByMAC.size} hostnames")
        lastNeighborEntries?.let { broadcastEnrichedEntries(it) }
    }

    override fun onBind(intent: Intent): IBinder = binder

    override fun onDestroy() {
        val sessions = synchronized(bridgeSessions) {
            val copied = bridgeSessions.toList()
            bridgeSessions.clear()
            copied
        }
        for (session in sessions) {
            try {
                session.close()
            } catch (_: Exception) {
            }
        }
        val autoRedirects = synchronized(autoRedirectLifecycle) {
            destroyed = true
            synchronized(autoRedirectSessions) {
                autoRedirectSessions.toList()
            }
        }
        for (session in autoRedirects) {
            try {
                session.closeSession()
            } catch (_: Exception) {
            }
        }
        val subscription = synchronized(neighborCallbacks) {
            stopTetheringMonitor()
            neighborSubscription.also { neighborSubscription = null }
        }
        subscription?.use { it.goClose() }
        neighborCallbacks.kill()
        super.onDestroy()
    }
}

internal fun parseEnvArray(sshEnv: Array<out String>?): MutableMap<String, String> {
    val env = mutableMapOf<String, String>()
    sshEnv?.forEach { entry ->
        val idx = entry.indexOf('=')
        if (idx > 0) env[entry.substring(0, idx)] = entry.substring(idx + 1)
    }
    return env
}

internal fun buildBasicEnvironment(
    sshEnv: Array<out String>?,
    shell: String,
    home: String,
    term: String?,
): Array<String> {
    val env = parseEnvArray(sshEnv)
    env["HOME"] = home
    env["PATH"] = "/system/bin:/system/xbin:/vendor/bin"
    env["SHELL"] = shell
    env["TMPDIR"] = "/data/local/tmp"
    if (!term.isNullOrEmpty()) {
        env["TERM"] = term
    }
    addAndroidSystemEnvironment(env)
    return env.map { (k, v) -> "$k=$v" }.toTypedArray()
}

internal fun addAndroidSystemEnvironment(env: MutableMap<String, String>) {
    val androidVars = arrayOf(
        "ANDROID_ASSETS", "ANDROID_DATA", "ANDROID_ROOT", "ANDROID_STORAGE",
        "EXTERNAL_STORAGE", "ASEC_MOUNTPOINT", "LOOP_MOUNTPOINT",
        "ANDROID_RUNTIME_ROOT", "ANDROID_ART_ROOT",
        "ANDROID_I18N_ROOT", "ANDROID_TZDATA_ROOT",
        "BOOTCLASSPATH", "DEX2OATBOOTCLASSPATH", "SYSTEMSERVERCLASSPATH",
    )
    for (name in androidVars) {
        val value = System.getenv(name)
        if (value != null) {
            env[name] = value
        }
    }
}
