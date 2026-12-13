package io.nekohasekai.sfa.bg

import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import io.nekohasekai.libbox.InterfaceUpdateListenerRef
import io.nekohasekai.sfa.Application
import java.net.NetworkInterface

object DefaultNetworkMonitor {

    @Volatile
    var defaultNetwork: Network? = null
    private val lock = Any()

    @Volatile
    private var listener: CloseableLease<InterfaceUpdateListenerRef>? = null

    suspend fun start() {
        defaultNetwork = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Application.connectivity.activeNetwork?.takeUnless(::isVPN)
        } else {
            null
        }
        DefaultNetworkListener.start(this) {
            defaultNetwork = it
            checkDefaultInterfaceUpdate(it)
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            defaultNetwork = DefaultNetworkListener.get()
        }
    }

    private fun isVPN(network: Network): Boolean {
        val capabilities = Application.connectivity.getNetworkCapabilities(network) ?: return true
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    suspend fun stop() {
        DefaultNetworkListener.stop(this)
    }

    suspend fun require(): Network {
        val network = defaultNetwork
        if (network != null) {
            return network
        }
        return DefaultNetworkListener.get()
    }

    fun setListener(listener: InterfaceUpdateListenerRef?) {
        val previous: CloseableLease<InterfaceUpdateListenerRef>?
        val current: CloseableLease<InterfaceUpdateListenerRef>?
        synchronized(lock) {
            previous = this.listener
            if (previous != null && previous.value === listener) {
                return
            }
            current = listener?.let(::CloseableLease)
            this.listener = current
        }
        previous?.close()
        if (current != null) {
            checkDefaultInterfaceUpdate(defaultNetwork)
        }
    }

    private fun checkDefaultInterfaceUpdate(newNetwork: Network?) {
        val listener = listener ?: return
        if (newNetwork != null) {
            for (times in 0 until 10) {
                if (listener.isClosed) return
                val linkProperties = Application.connectivity.getLinkProperties(newNetwork)
                if (linkProperties == null) {
                    Thread.sleep(100)
                    continue
                }
                val name = linkProperties.interfaceName ?: continue
                var interfaceIndex: Int
                try {
                    interfaceIndex = NetworkInterface.getByName(name).index
                } catch (e: Exception) {
                    Thread.sleep(100)
                    continue
                }
                listener.use { it.updateDefaultInterface(name, interfaceIndex, false, false) }
                return
            }
        } else {
            listener.use { it.updateDefaultInterface("", -1, false, false) }
        }
    }
}

internal class CloseableLease<T : AutoCloseable>(val value: T) {
    private var active = 1

    @Volatile
    var isClosed = false
        private set

    fun <R> use(block: (T) -> R): R? {
        synchronized(this) {
            if (isClosed) return null
            active++
        }
        return try {
            block(value)
        } finally {
            val shouldClose = synchronized(this) {
                --active == 0
            }
            if (shouldClose) {
                value.close()
            }
        }
    }

    fun close() {
        val shouldClose = synchronized(this) {
            if (isClosed) return
            isClosed = true
            --active == 0
        }
        if (shouldClose) {
            value.close()
        }
    }
}
