package io.nekohasekai.sfa.bg

import android.annotation.SuppressLint
import android.content.Intent
import android.net.NetworkCapabilities
import android.os.Build
import android.os.DeadObjectException
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.Settings
import android.system.OsConstants
import android.util.Log
import io.nekohasekai.libbox.AutoRedirectHandlerRef
import io.nekohasekai.libbox.AutoRedirectSession
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.BridgeSession
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.InterfaceTypeCellular
import io.nekohasekai.libbox.InterfaceTypeEthernet
import io.nekohasekai.libbox.InterfaceTypeOther
import io.nekohasekai.libbox.InterfaceTypeWIFI
import io.nekohasekai.libbox.InterfaceUpdateListenerRef
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.NeighborUpdateListenerRef
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.ShellSessionRef
import io.nekohasekai.libbox.TunOptionsRef
import io.nekohasekai.libbox.WIFIState
import io.nekohasekai.libbox.newConnectionOwner
import io.nekohasekai.libbox.newPlatformUser
import io.nekohasekai.libbox.newWIFIState
import io.nekohasekai.libbox.openNativePipeSession
import io.nekohasekai.libbox.openNativeShellSession
import io.nekohasekai.sfa.Application
import io.nekohasekai.sfa.constant.Action
import io.nekohasekai.sfa.vendor.PackageQueryManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.Inet6Address
import java.net.InetSocketAddress
import java.net.InterfaceAddress
import java.net.NetworkInterface
import java.security.KeyStore
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import io.nekohasekai.libbox.NeighborEntry as LibboxNeighborEntry
import io.nekohasekai.libbox.NetworkInterface as LibboxNetworkInterface
import io.nekohasekai.libbox.findConnectionOwner as libboxFindConnectionOwner

private val neighborLock = Any()
private var neighborCallback: NeighborTableCallback? = null

private class NeighborTableCallback(
    listener: NeighborUpdateListenerRef,
) : INeighborTableCallback.Stub() {
    val handle = CloseableLease(listener)

    override fun onNeighborTableUpdated(entries: ParceledListSlice<*>?) {
        if (entries == null) return
        @Suppress("UNCHECKED_CAST")
        val list = entries.list as List<NeighborEntry>
        val mapped = list.map { entry ->
            LibboxNeighborEntry(
                address = entry.address,
                macAddress = entry.macAddress,
                hostname = entry.hostname,
            )
        }
        handle.use { it.updateNeighborTable(mapped) }
    }
}

interface PlatformInterfaceWrapper : PlatformInterface {
    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    override fun autoDetectInterfaceControl(fd: Int) {
    }

    override fun openTun(options: TunOptionsRef?): Int {
        options?.close()
        error("android: tun inbound requires VPN service")
    }

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int,
    ): ConnectionOwner {
        try {
            val owner =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val uid =
                        Application.connectivity.getConnectionOwnerUid(
                            ipProtocol,
                            InetSocketAddress(sourceAddress, sourcePort),
                            InetSocketAddress(destinationAddress, destinationPort),
                        )
                    if (uid == Process.INVALID_UID) error("android: connection owner not found")
                    newConnectionOwner().also { it.userId = uid }
                } else {
                    checkNotNull(
                        libboxFindConnectionOwner(
                            ipProtocol,
                            sourceAddress,
                            sourcePort,
                            destinationAddress,
                            destinationPort,
                        ),
                    )
                }
            val packages = PackageQueryManager.getPackagesForUid(owner.userId)
            owner.userName = packages.firstOrNull() ?: ""
            owner.androidPackageNames = packages
            return owner
        } catch (e: Exception) {
            Log.e("PlatformInterface", "findConnectionOwner", e)
            e.printStackTrace(System.err)
            throw e
        }
    }

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListenerRef?) {
        DefaultNetworkMonitor.setListener(listener)
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListenerRef?) {
        DefaultNetworkMonitor.setListener(null)
        listener?.close()
    }

    override fun getInterfaces(): List<LibboxNetworkInterface> {
        val networks = Application.connectivity.allNetworks
        val networkInterfaces = NetworkInterface.getNetworkInterfaces().toList()
        val interfaces = mutableListOf<LibboxNetworkInterface>()
        for (network in networks) {
            val linkProperties = Application.connectivity.getLinkProperties(network) ?: continue
            val networkCapabilities =
                Application.connectivity.getNetworkCapabilities(network) ?: continue
            val name = linkProperties.interfaceName ?: continue
            val networkInterface =
                networkInterfaces.find { it.name == name } ?: continue
            val dnsServer = linkProperties.dnsServers.mapNotNull { it.hostAddress }
            val dnsSearchDomain =
                linkProperties.domains
                    ?.split(Regex("""[,\s]+"""))
                    ?.filter { it.isNotEmpty() }
                    .orEmpty()
            val gateway =
                linkProperties.routes
                    .filter { it.destination.prefixLength == 0 }
                    .mapNotNull { it.gateway }
                    .filterNot { it.isAnyLocalAddress }
                    .mapNotNull { it.hostAddress }
            val type =
                when {
                    networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> InterfaceTypeWIFI
                    networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> InterfaceTypeCellular
                    networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> InterfaceTypeEthernet
                    else -> InterfaceTypeOther
                }
            var mtu = 0
            runCatching {
                mtu = networkInterface.mtu
            }.onFailure {
                Log.e(
                    "PlatformInterface",
                    "failed to get mtu for interface $name",
                    it,
                )
            }
            val addresses = networkInterface.interfaceAddresses.map { it.toPrefix() }
            var dumpFlags = 0
            if (networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                dumpFlags = OsConstants.IFF_UP or OsConstants.IFF_RUNNING
            }
            if (networkInterface.isLoopback) {
                dumpFlags = dumpFlags or OsConstants.IFF_LOOPBACK
            }
            if (networkInterface.isPointToPoint) {
                dumpFlags = dumpFlags or OsConstants.IFF_POINTOPOINT
            }
            if (networkInterface.supportsMulticast()) {
                dumpFlags = dumpFlags or OsConstants.IFF_MULTICAST
            }
            val metered =
                !networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            interfaces.add(
                LibboxNetworkInterface(
                    index = networkInterface.index,
                    mtu = mtu,
                    name = name,
                    addresses = addresses,
                    flags = dumpFlags,
                    type = type,
                    dnsServer = dnsServer,
                    dnsSearchDomain = dnsSearchDomain,
                    gateway = gateway,
                    metered = metered,
                ),
            )
        }
        return interfaces
    }

    override fun underNetworkExtension(): Boolean = false

    override fun underAppStore(): Boolean = false

    override fun includeAllNetworks(): Boolean = false

    override fun clearDNSCache() {
    }

    override fun readWIFIState(): WIFIState? {
        @Suppress("DEPRECATION")
        val wifiInfo =
            Application.wifiManager.connectionInfo ?: return null
        var ssid = wifiInfo.ssid ?: ""
        if (ssid == "<unknown ssid>") {
            return newWIFIState("", "")
        }
        if (ssid.startsWith("\"") && ssid.endsWith("\"")) {
            ssid = ssid.substring(1, ssid.length - 1)
        }
        return newWIFIState(ssid, wifiInfo.bssid ?: "")
    }

    override fun localDNSTransport(): LocalDNSTransport? = LocalResolver

    override fun startNeighborMonitor(listener: NeighborUpdateListenerRef?) {
        if (listener == null) return
        val callback = NeighborTableCallback(listener)
        val previous = synchronized(neighborLock) {
            neighborCallback.also { neighborCallback = callback }
        }
        try {
            if (previous != null) {
                previous.handle.close()
                runBlocking(Dispatchers.IO) {
                    RootClient.unregisterNeighborTableCallback(previous)
                }
            }
            runBlocking(Dispatchers.IO) {
                RootClient.registerNeighborTableCallback(callback)
            }
        } catch (e: Throwable) {
            synchronized(neighborLock) {
                if (neighborCallback === callback) {
                    neighborCallback = null
                }
            }
            callback.handle.close()
            throw e
        }
    }

    override fun usePlatformShell(): Boolean = true

    override fun checkPlatformShell() {
        val available = RootClient.rootAvailable.value ?: runBlocking(Dispatchers.IO) {
            RootClient.checkRootAvailable()
        }
        if (!available) {
            error("missing root permission")
        }
    }

    override fun openShellSession(
        user: PlatformUser?,
        command: String,
        environ: List<String>,
        term: String,
        rows: Int,
        cols: Int,
    ): ShellSession = requireNotNull(user).use { user ->
        if (user.uid == Process.myUid()) {
            val resolved = ResolvedUser(user.username, user.uid, user.gid, user.homeDir)
            val shell = UserResolver.findShell(resolved)
            val shellEnv = buildBasicEnvironment(environ.toTypedArray(), shell, resolved.homeDir, term)
            val args = if (command.isEmpty()) {
                listOf("-" + File(shell).name)
            } else {
                listOf(File(shell).name, "-c", command)
            }
            val envList = shellEnv.toList()
            val nativeSession = checkNotNull(
                if (term.isEmpty()) {
                    openNativePipeSession(
                        shell,
                        resolved.homeDir,
                        args,
                        envList,
                        -1,
                        -1,
                        emptyList(),
                    )
                } else {
                    openNativeShellSession(
                        shell,
                        resolved.homeDir,
                        args,
                        envList,
                        term,
                        rows,
                        cols,
                        -1,
                        -1,
                        emptyList(),
                    )
                },
            )
            return@use NativeShellSessionWrapper(nativeSession)
        }
        val rootSession = runBlocking(Dispatchers.IO) {
            RootClient.openShellSession(
                user.username,
                command,
                environ.toTypedArray(),
                term,
                rows,
                cols,
            )
        }
        RootShellSessionWrapper(rootSession)
    }

    override fun readSystemSSHHostKey(): String {
        error("not supported")
    }

    override fun lookupSFTPServer(): String = runBlocking(Dispatchers.IO) {
        RootClient.lookupSFTPServer()
    }

    override fun tailscaleHostname(): String = Settings.Global.getString(
        Application.application.contentResolver,
        Settings.Global.DEVICE_NAME,
    )?.takeIf { it.isNotBlank() }
        ?: "${Build.MANUFACTURER} ${Build.MODEL}"

    override fun usePlatformBridge(): Boolean = RootClient.rootAvailable.value ?: runBlocking(Dispatchers.IO) {
        RootClient.checkRootAvailable()
    }

    override fun createBridge(options: BridgeOptions?): BridgeSession = requireNotNull(options).use { options ->
        val session = runBlocking(Dispatchers.IO) {
            RootClient.openBridge(
                options.bridgeName,
                options.mtu,
                options.inet4Port,
                options.inet6Port,
                options.ruleIndex,
                options.routeTable,
            )
        }
        try {
            val fileDescriptor = requireNotNull(session.fileDescriptor) { "missing bridge file descriptor" }
            val name: String
            val inet6Active: Boolean
            try {
                name = session.name
                inet6Active = session.isInet6Active
            } catch (e: Throwable) {
                fileDescriptor.close()
                throw e
            }
            RootBridgeSessionWrapper(session, fileDescriptor, name, inet6Active)
        } catch (e: Throwable) {
            runCatching { session.close() }
            throw e
        }
    }

    override fun usePlatformAutoRedirect(): Boolean = runBlocking(Dispatchers.IO) {
        RootClient.checkRootAvailable()
    }

    override fun createAutoRedirect(options: ByteArray, handler: AutoRedirectHandlerRef?): AutoRedirectSession {
        val binderHandler = AutoRedirectHandlerBinder(requireNotNull(handler))
        val session = try {
            runBlocking(Dispatchers.IO) {
                RootClient.startAutoRedirect(options, binderHandler)
            }
        } catch (e: Throwable) {
            binderHandler.handle.close()
            throw e
        }
        return try {
            RootAutoRedirectSessionWrapper(session, binderHandler)
        } catch (e: Throwable) {
            try {
                session.close()
            } catch (_: DeadObjectException) {
            } finally {
                binderHandler.handle.close()
            }
            throw e
        }
    }

    private class AutoRedirectHandlerBinder(
        handler: AutoRedirectHandlerRef,
    ) : IAutoRedirectHandler.Stub() {
        val handle = CloseableLease(handler)

        override fun writeLog(level: Int, message: String?) {
            handle.use { it.writeLog(level, message ?: "") }
        }

        // Binder only marshals a handful of exception types; a Go error escaping here
        // reaches the root service as a bare failure without the message, so it is
        // converted to IllegalStateException.
        override fun getJudgeFlow(): ParcelFileDescriptor = handle.use {
            try {
                ParcelFileDescriptor.adoptFd(it.judgeFlowFileDescriptor())
            } catch (e: Exception) {
                throw IllegalStateException(e.message ?: e.toString())
            }
        } ?: throw IllegalStateException("auto-redirect handler closed")

        override fun getRedirectListener(): ParcelFileDescriptor = handle.use {
            try {
                ParcelFileDescriptor.adoptFd(it.redirectListenerFileDescriptor())
            } catch (e: Exception) {
                throw IllegalStateException(e.message ?: e.toString())
            }
        } ?: throw IllegalStateException("auto-redirect handler closed")

        override fun getRouteAddressSet(): ParcelFileDescriptor = handle.use {
            try {
                ParcelFileDescriptor.adoptFd(it.routeAddressSetFileDescriptor())
            } catch (e: Exception) {
                throw IllegalStateException(e.message ?: e.toString())
            }
        } ?: throw IllegalStateException("auto-redirect handler closed")
    }

    // Without a bypass flag on the queue rules, a root process dying while the
    // VPN is up leaves every new flow of VPN apps dropped in the kernel, so the
    // service is stopped instead of running with a dead network.
    private class RootAutoRedirectSessionWrapper(
        private val session: IAutoRedirectSession,
        private val handler: AutoRedirectHandlerBinder,
    ) : AutoRedirectSession,
        IBinder.DeathRecipient {
        init {
            session.asBinder().linkToDeath(this, 0)
        }

        override fun binderDied() {
            Log.e("PlatformInterface", "auto-redirect root service died, stopping service")
            Application.application.sendBroadcast(
                Intent(Action.SERVICE_CLOSE).setPackage(Application.application.packageName),
            )
        }

        override fun goClose() {
            try {
                session.asBinder().unlinkToDeath(this, 0)
            } catch (_: NoSuchElementException) {
            }
            try {
                session.close()
            } catch (_: DeadObjectException) {
            } finally {
                handler.handle.close()
            }
        }

        override fun updateRouteAddressSet() {
            session.updateRouteAddressSet()
        }
    }

    override fun lookupUser(username: String): PlatformUser {
        val resolved = UserResolver.resolve(username, PackageQueryManager::getApplicationInfo)
        val platformUser = newPlatformUser()
        platformUser.username = resolved.packageName
        platformUser.uid = resolved.uid
        platformUser.gid = resolved.gid
        platformUser.homeDir = resolved.homeDir
        return platformUser
    }

    override fun registerMyInterface(name: String) {
    }

    override fun closeNeighborMonitor(listener: NeighborUpdateListenerRef?) {
        val callback = synchronized(neighborLock) {
            neighborCallback.also { neighborCallback = null }
        }
        callback?.handle?.close()
        if (listener != null && listener !== callback?.handle?.value) {
            listener.close()
        }
        if (callback != null) {
            runBlocking(Dispatchers.IO) {
                RootClient.unregisterNeighborTableCallback(callback)
            }
        }
    }

    private class RootBridgeSessionWrapper(
        private val session: IBridgeSession,
        fileDescriptor: ParcelFileDescriptor,
        private val bridgeName: String,
        private val bridgeInet6Active: Boolean,
    ) : BridgeSession {
        private var fileDescriptor: ParcelFileDescriptor? = fileDescriptor

        @Synchronized
        override fun fileDescriptor(): Int {
            val pfd = fileDescriptor ?: return -1
            fileDescriptor = null
            return pfd.detachFd()
        }

        override fun name(): String = bridgeName

        override fun inet6Active(): Boolean = bridgeInet6Active

        override fun setEgress(interfaceName: String) {
            session.setEgress(interfaceName)
        }

        override fun goClose() {
            val pfd = synchronized(this) {
                fileDescriptor.also { fileDescriptor = null }
            }
            pfd?.close()
            session.close()
        }
    }

    private class NativeShellSessionWrapper(
        private val session: ShellSessionRef,
    ) : ShellSession {
        override fun masterFD(): Int = session.masterFD()

        override fun stderrFD(): Int = session.stderrFD()

        override fun resize(rows: Int, cols: Int) {
            session.resize(rows, cols)
        }

        override fun signal(signal: Int) {
            session.signal(signal)
        }

        override fun waitExit(): Int = session.waitExit()

        override fun goClose() {
            session.use { it.goClose() }
        }
    }

    private class RootShellSessionWrapper(
        private val rootSession: IRootShellSession,
    ) : ShellSession {
        private val masterPfd: ParcelFileDescriptor = rootSession.masterFD
        private val stderrPfd: ParcelFileDescriptor? = rootSession.stderrFD

        override fun masterFD(): Int = masterPfd.fd

        override fun stderrFD(): Int = stderrPfd?.fd ?: -1

        override fun resize(rows: Int, cols: Int) {
            rootSession.resize(rows, cols)
        }

        override fun signal(signal: Int) {
            rootSession.signal(signal)
        }

        override fun waitExit(): Int = rootSession.waitFor()

        override fun goClose() {
            masterPfd.close()
            stderrPfd?.close()
            rootSession.close()
        }
    }

    private fun InterfaceAddress.toPrefix(): String = if (address is Inet6Address) {
        "${Inet6Address.getByAddress(address.address).hostAddress}/$networkPrefixLength"
    } else {
        "${address.hostAddress}/$networkPrefixLength"
    }

    private val NetworkInterface.flags: Int
        @SuppressLint("SoonBlockedPrivateApi")
        get() {
            val getFlagsMethod = NetworkInterface::class.java.getDeclaredMethod("getFlags")
            return getFlagsMethod.invoke(this) as Int
        }
}
