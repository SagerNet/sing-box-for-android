package io.nekohasekai.sfa.compose.screen.tools

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import io.nekohasekai.libbox.NetBirdEndpointStatus
import io.nekohasekai.libbox.NetBirdExitNodeNetwork
import io.nekohasekai.libbox.NetBirdExitNodePeer
import io.nekohasekai.libbox.NetBirdExitNodeSelection
import io.nekohasekai.libbox.NetBirdNetwork
import io.nekohasekai.libbox.NetBirdPeer
import io.nekohasekai.libbox.NetBirdStatusHandler
import io.nekohasekai.libbox.NetBirdStatusSubscription
import io.nekohasekai.sfa.compose.base.BaseViewModel
import io.nekohasekai.sfa.utils.CommandTarget
import io.nekohasekai.sfa.utils.StreamSubscription
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val NetBirdPeer.displayName: String
    get() = hostName.ifEmpty { netBirdIPs.firstOrNull() ?: publicKey }

private val NetBirdPeer.sortOrder: Int
    get() = when (connection) {
        "connected" -> 0
        "connecting", "idle" -> 1
        else -> 2
    }

internal val NetBirdEndpointStatus.hasExitNodeOptions: Boolean
    get() = exitNodes.isNotEmpty() || exitNode.defaultExitNode.isNotEmpty() ||
        exitNode.selection.mode == NetBirdExitNodeNetwork || exitNode.selection.mode == NetBirdExitNodePeer

internal fun NetBirdEndpointStatus.peerName(publicKey: String): String = peers.firstOrNull { it.publicKey == publicKey }?.displayName ?: publicKey

internal val NetBirdEndpointStatus.exitNodeSelectionName: String
    get() = when (exitNode.selection.mode) {
        NetBirdExitNodeNetwork -> exitNode.selection.networkID
        NetBirdExitNodePeer -> peerName(exitNode.selection.publicKey)
        else -> exitNode.defaultExitNode
    }

data class NetBirdStatusState(
    val endpoint: NetBirdEndpointStatus? = null,
    val pendingNetworks: Map<String, Boolean> = emptyMap(),
    val subscriptionError: String? = null,
) {
    fun isEnabled(network: NetBirdNetwork): Boolean = pendingNetworks[network.id] ?: network.enabled
}

class NetBirdStatusViewModel(savedStateHandle: SavedStateHandle) : BaseViewModel<NetBirdStatusState, Nothing>() {
    val endpointTag: String = checkNotNull(savedStateHandle["endpointTag"])
    private val subscription = StreamSubscription<NetBirdStatusSubscription> { it.use { sub -> sub.goClose() } }

    override fun createInitialState() = NetBirdStatusState()

    init {
        val token = subscription.open()
        val handler = object : NetBirdStatusHandler {
            override fun onStatusUpdate(status: NetBirdEndpointStatus) {
                val peers = status.peers.sortedWith(compareBy({ it.sortOrder }, { it.displayName }))
                viewModelScope.launch {
                    if (!subscription.isCurrent(token)) return@launch
                    updateState {
                        NetBirdStatusState(
                            endpoint = status.copy(peers = peers),
                            pendingNetworks = pendingNetworks.filter { (id, enabled) ->
                                status.networks.any { it.id == id && it.enabled != enabled }
                            },
                        )
                    }
                }
            }

            override fun onError(message: String) {
                viewModelScope.launch {
                    if (!subscription.isCurrent(token)) return@launch
                    subscription.discard(token)
                    updateState { NetBirdStatusState(subscriptionError = message) }
                }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val session = CommandTarget.useStandaloneClient { checkNotNull(it.subscribeNetBirdStatus(endpointTag, handler)) }
                subscription.store(token, session)
            } catch (e: Exception) {
                handler.onError(e.message ?: e.toString())
            }
        }
    }

    override fun onCleared() {
        subscription.close()
        super.onCleared()
    }

    fun login() {
        launch {
            withContext(Dispatchers.IO) { CommandTarget.useStandaloneClient { it.netBirdLogin(endpointTag) } }
        }
    }

    fun logout() {
        launch {
            withContext(Dispatchers.IO) { CommandTarget.useStandaloneClient { it.netBirdLogout(endpointTag) } }
        }
    }

    fun setExitNode(selection: NetBirdExitNodeSelection, onSuccess: () -> Unit) {
        launch {
            withContext(Dispatchers.IO) { CommandTarget.useStandaloneClient { it.setNetBirdExitNode(endpointTag, selection) } }
            onSuccess()
        }
    }

    fun setNetwork(id: String, enabled: Boolean) {
        updateState { copy(pendingNetworks = pendingNetworks + (id to enabled)) }
        launch(onError = {
            updateState { copy(pendingNetworks = pendingNetworks - id) }
            sendError(it)
        }) {
            withContext(Dispatchers.IO) { CommandTarget.useStandaloneClient { it.setNetBirdNetworks(endpointTag, listOf(id), enabled) } }
        }
    }
}
