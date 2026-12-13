package io.nekohasekai.sfa.utils

import android.util.Log
import io.nekohasekai.libbox.CommandClashMode
import io.nekohasekai.libbox.CommandClientHandler
import io.nekohasekai.libbox.CommandConnections
import io.nekohasekai.libbox.CommandGroup
import io.nekohasekai.libbox.CommandLog
import io.nekohasekai.libbox.CommandOutbounds
import io.nekohasekai.libbox.CommandStatus
import io.nekohasekai.libbox.ConnectionEvents
import io.nekohasekai.libbox.LogEntry
import io.nekohasekai.libbox.OutboundGroup
import io.nekohasekai.libbox.OutboundGroupItem
import io.nekohasekai.libbox.StatusMessage
import io.nekohasekai.libbox.newCommandClient
import io.nekohasekai.libbox.newCommandClientOptions
import io.nekohasekai.libbox.newRemoteCommandClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch

open class CommandClient(
    private val scope: CoroutineScope,
    private val connectionTypes: List<ConnectionType>,
    private val handler: Handler,
    private val localOnly: Boolean = false,
) {
    constructor(
        scope: CoroutineScope,
        connectionType: ConnectionType,
        handler: Handler,
        localOnly: Boolean = false,
    ) : this(scope, listOf(connectionType), handler, localOnly)

    private val additionalHandlers = mutableListOf<Handler>()
    private var cachedGroups: MutableList<OutboundGroup>? = null
    private var cachedOutbounds: List<OutboundGroupItem>? = null

    fun addHandler(handler: Handler) {
        synchronized(additionalHandlers) {
            if (!additionalHandlers.contains(handler)) {
                additionalHandlers.add(handler)
                cachedGroups?.let { groups ->
                    handler.updateGroups(groups)
                }
                cachedOutbounds?.let { outbounds ->
                    handler.updateOutbounds(outbounds)
                }
            }
        }
    }

    fun removeHandler(handler: Handler) {
        synchronized(additionalHandlers) {
            additionalHandlers.remove(handler)
        }
    }

    private fun getAllHandlers(): List<Handler> = synchronized(additionalHandlers) {
        listOf(handler) + additionalHandlers
    }

    enum class ConnectionType {
        Status,
        Groups,
        Log,
        ClashMode,
        Connections,
        Outbounds,
    }

    interface Handler {
        fun onConnected() {}

        fun onDisconnected() {}

        fun onConnectionError(message: String) {}

        fun updateStatus(status: StatusMessage) {}

        fun setDefaultLogLevel(level: Int) {}

        fun clearLogs() {}

        fun appendLogs(message: List<LogEntry>) {}

        fun updateGroups(newGroups: MutableList<OutboundGroup>) {}

        fun updateOutbounds(outbounds: List<OutboundGroupItem>) {}

        fun initializeClashMode(modeList: List<String>, currentMode: String) {}

        fun updateClashMode(newMode: String) {}

        fun writeConnectionEvents(events: ConnectionEvents) {}
    }

    private val access = Any()
    private var connectionEpoch = 0
    private var commandClient: io.nekohasekai.libbox.CommandClient? = null

    fun connect() {
        val epoch: Int
        val previousClient: io.nekohasekai.libbox.CommandClient?
        synchronized(access) {
            epoch = ++connectionEpoch
            previousClient = commandClient
            commandClient = null
        }
        // A remote connect dials over the network and blocks until the probe
        // completes, so it must run off the main thread.
        if (previousClient != null) {
            // The dropped Go-side Disconnected callback is suppressed by the epoch
            // bump, so the owner-initiated disconnect is reported deterministically.
            getAllHandlers().forEach { it.onDisconnected() }
        }
        scope.launch(Dispatchers.IO) {
            previousClient?.use { client ->
                runCatching {
                    client.disconnect()
                }
            }
            val remoteServer = if (localOnly) null else CommandTarget.remoteServer
            val newClient: io.nekohasekai.libbox.CommandClient
            try {
                newClient =
                    newCommandClientOptions().use { options ->
                        connectionTypes.forEach { connectionType ->
                            val command =
                                when (connectionType) {
                                    ConnectionType.Status -> CommandStatus
                                    ConnectionType.Groups -> CommandGroup
                                    ConnectionType.Log -> CommandLog
                                    ConnectionType.ClashMode -> CommandClashMode
                                    ConnectionType.Connections -> CommandConnections
                                    ConnectionType.Outbounds -> CommandOutbounds
                                }
                            options.addCommand(command)
                        }
                        options.statusInterval = 1 * 1000 * 1000 * 1000
                        if (remoteServer != null) {
                            CommandTarget.libboxOptions(remoteServer).use { remoteOptions ->
                                checkNotNull(
                                    newRemoteCommandClient(
                                        ClientHandler(epoch),
                                        options,
                                        remoteOptions,
                                    ),
                                )
                            }
                        } else {
                            checkNotNull(newCommandClient(ClientHandler(epoch), options))
                        }
                    }
                try {
                    newClient.connect()
                } catch (e: Throwable) {
                    newClient.use {
                        runCatching {
                            it.disconnect()
                        }
                    }
                    throw e
                }
            } catch (e: Exception) {
                Log.d("CommandClient", "connect failed", e)
                if (isActiveEpoch(epoch)) {
                    handler.onConnectionError(e.message ?: e.toString())
                }
                return@launch
            }
            val stale =
                synchronized(access) {
                    if (epoch != connectionEpoch) {
                        true
                    } else {
                        commandClient = newClient
                        false
                    }
                }
            if (stale) {
                newClient.use {
                    runCatching {
                        it.disconnect()
                    }
                }
            }
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    fun disconnect() {
        val client: io.nekohasekai.libbox.CommandClient?
        synchronized(access) {
            connectionEpoch++
            client = commandClient
            commandClient = null
        }
        if (client != null) {
            getAllHandlers().forEach { it.onDisconnected() }
            // The owning scope may already be cancelled when this is called from
            // ViewModel.onCleared, so the connection is released independently.
            GlobalScope.launch(Dispatchers.IO) {
                client.use {
                    runCatching {
                        it.disconnect()
                    }
                }
            }
        }
    }

    private fun isActiveEpoch(epoch: Int): Boolean = synchronized(access) { epoch == connectionEpoch }

    private inner class ClientHandler(private val epoch: Int) : CommandClientHandler {
        override fun connected() {
            if (!isActiveEpoch(epoch)) return
            getAllHandlers().forEach { it.onConnected() }
            Log.d("CommandClient", "connected")
        }

        override fun disconnected(message: String) {
            if (!isActiveEpoch(epoch)) return
            getAllHandlers().forEach { it.onDisconnected() }
            if (message.isNotEmpty()) {
                handler.onConnectionError(message)
            }
            Log.d("CommandClient", "disconnected: $message")
        }

        override fun writeGroups(message: List<OutboundGroup>) {
            if (!isActiveEpoch(epoch)) {
                return
            }
            val groups = message.toMutableList()
            cachedGroups = groups
            getAllHandlers().forEach { it.updateGroups(groups) }
        }

        override fun writeOutbounds(message: List<OutboundGroupItem>) {
            if (!isActiveEpoch(epoch)) {
                return
            }
            cachedOutbounds = message
            getAllHandlers().forEach { it.updateOutbounds(message) }
        }

        override fun setDefaultLogLevel(level: Int) {
            if (!isActiveEpoch(epoch)) return
            getAllHandlers().forEach { it.setDefaultLogLevel(level) }
        }

        override fun clearLogs() {
            if (!isActiveEpoch(epoch)) return
            getAllHandlers().forEach { it.clearLogs() }
        }

        override fun writeLogs(messageList: List<LogEntry>) {
            if (!isActiveEpoch(epoch)) {
                return
            }
            getAllHandlers().forEach { it.appendLogs(messageList) }
        }

        override fun writeStatus(message: StatusMessage) {
            if (!isActiveEpoch(epoch)) return
            getAllHandlers().forEach { it.updateStatus(message) }
        }

        override fun initializeClashMode(modeList: List<String>, currentMode: String) {
            if (!isActiveEpoch(epoch)) return
            getAllHandlers().forEach { it.initializeClashMode(modeList, currentMode) }
        }

        override fun updateClashMode(newMode: String) {
            if (!isActiveEpoch(epoch)) return
            getAllHandlers().forEach { it.updateClashMode(newMode) }
        }

        override fun writeConnectionEvents(events: ConnectionEvents?) {
            if (events == null) return
            events.use { pendingEvents ->
                if (!isActiveEpoch(epoch)) return
                getAllHandlers().forEach { it.writeConnectionEvents(pendingEvents) }
            }
        }
    }
}
