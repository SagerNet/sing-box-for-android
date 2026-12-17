package io.nekohasekai.sfa.compose.screen.tools

import androidx.lifecycle.viewModelScope
import io.nekohasekai.libbox.CommandClient
import io.nekohasekai.libbox.VPNAuthTarget
import io.nekohasekai.libbox.VPNBrowserResult
import io.nekohasekai.libbox.VPNEndpointStatus
import io.nekohasekai.libbox.VPNFormValue
import io.nekohasekai.libbox.VPNStatusHandler
import io.nekohasekai.libbox.VPNStatusSubscription
import io.nekohasekai.libbox.VPNStatusUpdate
import io.nekohasekai.sfa.compose.base.BaseViewModel
import io.nekohasekai.sfa.utils.CommandTarget
import io.nekohasekai.sfa.utils.StreamSubscription
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class VPNStatusState(val endpoints: List<VPNEndpointStatus> = emptyList()) {
    private val counts = endpoints.groupingBy { it.protocolName }.eachCount()

    fun title(endpoint: VPNEndpointStatus): String = if (counts.getValue(endpoint.protocolName) > 1) {
        "${endpoint.protocolName}: ${endpoint.endpointTag}"
    } else {
        endpoint.protocolName
    }
}

class VPNStatusViewModel : BaseViewModel<VPNStatusState, Nothing>() {
    private val subscription = StreamSubscription<VPNStatusSubscription> { it.use { sub -> sub.goClose() } }

    override fun createInitialState() = VPNStatusState()

    fun subscribe() {
        val token = subscription.open()
        val handler = object : VPNStatusHandler {
            override fun onStatusUpdate(status: VPNStatusUpdate) {
                viewModelScope.launch {
                    if (subscription.isCurrent(token)) updateState { VPNStatusState(status.endpoints) }
                }
            }

            override fun onError(message: String) {
                viewModelScope.launch {
                    if (!subscription.isCurrent(token)) return@launch
                    subscription.discard(token)
                    updateState { VPNStatusState() }
                    sendErrorMessage(message)
                }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val session = CommandTarget.useStandaloneClient { checkNotNull(it.subscribeVPNStatus(handler)) }
                subscription.store(token, session)
            } catch (e: Exception) {
                handler.onError(e.message ?: e.toString())
            }
        }
    }

    fun cancel() {
        subscription.close()
        updateState { VPNStatusState() }
    }

    override fun onCleared() {
        cancel()
        super.onCleared()
    }

    suspend fun submitFormResponse(target: VPNAuthTarget, values: Map<String, String>): Boolean = respond {
        it.submitVPNFormResponse(target, values.map { (key, value) -> VPNFormValue(key, value) })
    }

    suspend fun submitBrowserResponse(target: VPNAuthTarget, result: VPNBrowserResult): Boolean = respond {
        it.submitVPNBrowserResponse(target, result)
    }

    suspend fun requestDeviceCode(target: VPNAuthTarget): Boolean = respond {
        it.requestVPNDeviceCode(target)
    }

    private suspend fun respond(action: (CommandClient) -> Unit): Boolean = withContext(Dispatchers.IO) {
        try {
            CommandTarget.useStandaloneClient(action)
            true
        } catch (e: Exception) {
            sendError(e)
            false
        }
    }
}
