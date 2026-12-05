package io.nekohasekai.sfa.compose.screen.tools

import androidx.lifecycle.viewModelScope
import io.nekohasekai.libbox.TailscaleStatusHandler
import io.nekohasekai.libbox.TailscaleStatusSubscription
import io.nekohasekai.libbox.TailscaleStatusUpdate
import io.nekohasekai.sfa.compose.base.BaseViewModel
import io.nekohasekai.sfa.utils.CommandTarget
import io.nekohasekai.sfa.utils.StreamSubscription
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class TailscalePeerData(
    val id: String,
    val stableID: String,
    val hostName: String,
    val dnsName: String,
    val os: String,
    val tailscaleIPs: List<String>,
    val sshHostKeys: List<String>,
    val online: Boolean,
    val exitNode: Boolean,
    val exitNodeOption: Boolean,
    val shareeNode: Boolean,
    val expired: Boolean,
    val active: Boolean,
    val rxBytes: Long,
    val txBytes: Long,
    val keyExpiry: Long,
    val lastSeen: Long,
    val canReceiveFiles: Boolean,
) {
    val displayName: String get() = dnsName.substringBefore(".").ifEmpty { hostName }
}

data class TailscaleUserGroupData(
    val id: Long,
    val loginName: String,
    val displayName: String,
    val profilePicURL: String,
    val peers: List<TailscalePeerData>,
)

data class TailscaleEndpointData(
    val endpointTag: String,
    val backendState: String,
    val stateText: String,
    val authURL: String,
    val networkName: String,
    val magicDNSSuffix: String,
    val selfPeer: TailscalePeerData?,
    val exitNode: TailscalePeerData?,
    val userGroups: List<TailscaleUserGroupData>,
    val keyAuth: Boolean,
    val canShareFiles: Boolean,
    val waitingFileCount: Int,
    val receivingFileCount: Int,
    val unreadFileCount: Int,
) {
    val taildropFileCount: Int get() = waitingFileCount + receivingFileCount

    val hasExitNodeCandidates: Boolean
        get() {
            if (exitNode != null) return true
            val selfStableID = selfPeer?.stableID
            return userGroups.any { group ->
                group.peers.any { it.exitNodeOption && it.stableID != selfStableID }
            }
        }
}

data class TailscaleStatusState(
    val endpoints: List<TailscaleEndpointData> = emptyList(),
    val isSubscribed: Boolean = false,
    val hasUpdate: Boolean = false,
    val supportsReauthenticate: Boolean = false,
)

class TailscaleStatusViewModel : BaseViewModel<TailscaleStatusState, Nothing>() {
    companion object {
        private const val MIN_API_VERSION_REAUTHENTICATE = 5
    }

    private val statusSubscription = StreamSubscription<TailscaleStatusSubscription> { it.close() }

    override fun createInitialState() = TailscaleStatusState()

    fun subscribe() {
        if (currentState.isSubscribed) return
        val token = statusSubscription.open()
        updateState { copy(isSubscribed = true) }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val client = CommandTarget.standaloneClient()
                val supportsReauthenticate = client.getAPIVersion() >= MIN_API_VERSION_REAUTHENTICATE
                viewModelScope.launch {
                    if (!currentState.isSubscribed) return@launch
                    updateState { copy(supportsReauthenticate = supportsReauthenticate) }
                }
                val session = client
                    .subscribeTailscaleStatus(object : TailscaleStatusHandler {
                        override fun onStatusUpdate(status: TailscaleStatusUpdate) {
                            val endpoints = convertUpdate(status)
                            viewModelScope.launch {
                                if (!currentState.isSubscribed) return@launch
                                updateState { copy(endpoints = endpoints, hasUpdate = true) }
                            }
                        }

                        override fun onError(message: String) {
                            statusSubscription.discard(token)
                            viewModelScope.launch {
                                if (!currentState.isSubscribed) return@launch
                                updateState {
                                    copy(endpoints = emptyList(), isSubscribed = false, hasUpdate = false, supportsReauthenticate = false)
                                }
                                sendErrorMessage(message)
                            }
                        }
                    })
                statusSubscription.store(token, session)
            } catch (_: Exception) {
                viewModelScope.launch {
                    updateState {
                        copy(endpoints = emptyList(), isSubscribed = false, hasUpdate = false, supportsReauthenticate = false)
                    }
                }
            }
        }
    }

    fun cancel() {
        statusSubscription.close()
        updateState {
            copy(endpoints = emptyList(), isSubscribed = false, hasUpdate = false, supportsReauthenticate = false)
        }
    }

    fun setExitNode(endpointTag: String, stableID: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                CommandTarget.standaloneClient().setTailscaleExitNode(endpointTag, stableID)
            } catch (e: Exception) {
                sendErrorMessage(e.message ?: "set exit node failed")
            }
        }
    }

    fun logout(endpointTag: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                CommandTarget.standaloneClient().tailscaleLogout(endpointTag)
            } catch (e: Exception) {
                sendErrorMessage(e.message ?: "logout failed")
            }
        }
    }

    suspend fun reauthenticate(endpointTag: String): Boolean = withContext(Dispatchers.IO) {
        try {
            CommandTarget.standaloneClient().tailscaleReauthenticate(endpointTag)
            true
        } catch (e: Exception) {
            sendErrorMessage(e.message ?: "reauthenticate failed")
            false
        }
    }

    fun endpoint(tag: String): TailscaleEndpointData? = currentState.endpoints.firstOrNull { it.endpointTag == tag }

    fun peer(endpointTag: String, peerId: String): TailscalePeerData? {
        val ep = endpoint(endpointTag) ?: return null
        if (ep.selfPeer?.id == peerId) return ep.selfPeer
        for (group in ep.userGroups) {
            val found = group.peers.firstOrNull { it.id == peerId }
            if (found != null) return found
        }
        return null
    }

    override fun onCleared() {
        cancel()
        super.onCleared()
    }

    private fun convertUpdate(status: TailscaleStatusUpdate): List<TailscaleEndpointData> {
        val endpoints = mutableListOf<TailscaleEndpointData>()
        val iterator = status.endpoints()
        while (iterator.hasNext()) {
            endpoints.add(convertEndpoint(iterator.next()))
        }
        return endpoints
    }

    private fun convertEndpoint(
        endpoint: io.nekohasekai.libbox.TailscaleEndpointStatus,
    ): TailscaleEndpointData {
        val userGroups = mutableListOf<TailscaleUserGroupData>()
        val groupIterator = endpoint.userGroups()
        while (groupIterator.hasNext()) {
            userGroups.add(convertUserGroup(groupIterator.next()))
        }
        val self = endpoint.getSelf()
        val exitNode = endpoint.exitNode
        return TailscaleEndpointData(
            endpointTag = endpoint.endpointTag,
            backendState = endpoint.backendState,
            stateText = endpoint.stateText,
            authURL = endpoint.authURL,
            networkName = endpoint.networkName,
            magicDNSSuffix = endpoint.magicDNSSuffix,
            selfPeer = if (self != null) convertPeer(self) else null,
            exitNode = if (exitNode != null) convertPeer(exitNode) else null,
            userGroups = userGroups,
            keyAuth = endpoint.keyAuth,
            canShareFiles = endpoint.canShareFiles,
            waitingFileCount = endpoint.waitingFileCount,
            receivingFileCount = endpoint.receivingFileCount,
            unreadFileCount = endpoint.unreadFileCount,
        )
    }

    private fun convertUserGroup(
        group: io.nekohasekai.libbox.TailscaleUserGroup,
    ): TailscaleUserGroupData {
        val peers = mutableListOf<TailscalePeerData>()
        val peerIterator = group.peers()
        while (peerIterator.hasNext()) {
            peers.add(convertPeer(peerIterator.next()))
        }
        return TailscaleUserGroupData(
            id = group.userID,
            loginName = group.loginName,
            displayName = group.displayName,
            profilePicURL = group.profilePicURL,
            peers = peers,
        )
    }

    private fun convertPeer(peer: io.nekohasekai.libbox.TailscalePeer): TailscalePeerData {
        val ips = mutableListOf<String>()
        val ipIterator = peer.tailscaleIPs()
        while (ipIterator.hasNext()) {
            ips.add(ipIterator.next())
        }
        val sshKeys = mutableListOf<String>()
        val keyIterator = peer.sshHostKeys()
        while (keyIterator.hasNext()) {
            sshKeys.add(keyIterator.next())
        }
        val dnsName = peer.getDNSName()
        return TailscalePeerData(
            id = if (dnsName.isNotEmpty()) dnsName else peer.hostName,
            stableID = peer.stableID,
            hostName = peer.hostName,
            dnsName = dnsName,
            os = peer.getOS(),
            tailscaleIPs = ips,
            sshHostKeys = sshKeys,
            online = peer.online,
            exitNode = peer.exitNode,
            exitNodeOption = peer.exitNodeOption,
            shareeNode = peer.shareeNode,
            expired = peer.expired,
            active = peer.active,
            rxBytes = peer.rxBytes,
            txBytes = peer.txBytes,
            keyExpiry = peer.keyExpiry,
            lastSeen = peer.lastSeen,
            canReceiveFiles = peer.canReceiveFiles,
        )
    }
}
