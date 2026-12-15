package io.nekohasekai.sfa.utils

import io.nekohasekai.libbox.RemoteConnectionOptions
import io.nekohasekai.libbox.newStandaloneCommandClient
import io.nekohasekai.libbox.newStandaloneRemoteCommandClient
import io.nekohasekai.sfa.database.RemoteServer

object CommandTarget {
    private val access = Any()
    private var activeRemoteServer: RemoteServer? = null
    private var sharedRemoteClient: io.nekohasekai.libbox.CommandClient? = null

    val remoteServer: RemoteServer?
        get() = synchronized(access) { activeRemoteServer }

    val isRemote: Boolean
        get() = remoteServer != null

    fun setRemoteServer(server: RemoteServer?) {
        val previousClient: io.nekohasekai.libbox.CommandClient?
        synchronized(access) {
            previousClient = sharedRemoteClient
            sharedRemoteClient = null
            activeRemoteServer = server
        }
        previousClient?.use {
            runCatching {
                it.disconnect()
            }
        }
    }

    fun libboxOptions(server: RemoteServer) = RemoteConnectionOptions(RemoteServer.connectURL(server.url), server.secret)

    @PublishedApi
    internal fun sharedRemoteClient(): io.nekohasekai.libbox.CommandClient? = synchronized(access) {
        val server = activeRemoteServer ?: return null
        sharedRemoteClient ?: checkNotNull(newStandaloneRemoteCommandClient(libboxOptions(server))).also { sharedRemoteClient = it }
    }

    inline fun <T> useStandaloneClient(block: (io.nekohasekai.libbox.CommandClient) -> T): T {
        val remoteClient = sharedRemoteClient() ?: return checkNotNull(newStandaloneCommandClient()).use(block)
        return block(remoteClient)
    }

    fun ownedStandaloneClient(): io.nekohasekai.libbox.CommandClient {
        val server = remoteServer ?: return checkNotNull(newStandaloneCommandClient())
        return checkNotNull(newStandaloneRemoteCommandClient(libboxOptions(server)))
    }
}
