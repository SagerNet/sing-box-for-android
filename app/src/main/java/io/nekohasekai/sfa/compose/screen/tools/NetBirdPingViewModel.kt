package io.nekohasekai.sfa.compose.screen.tools

import androidx.lifecycle.viewModelScope
import io.nekohasekai.libbox.NetBirdPingHandler
import io.nekohasekai.libbox.NetBirdPingResult
import io.nekohasekai.libbox.NetBirdPingSession
import io.nekohasekai.sfa.compose.base.BaseViewModel
import io.nekohasekai.sfa.utils.CommandTarget
import io.nekohasekai.sfa.utils.StreamSubscription
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

data class NetBirdPingState(
    val isRunning: Boolean = false,
    val lastResult: NetBirdPingResult? = null,
    val latencyHistory: List<Float> = emptyList(),
    val error: String = "",
)

class NetBirdPingViewModel : BaseViewModel<NetBirdPingState, Nothing>() {
    private val ping = StreamSubscription<NetBirdPingSession> { it.use { session -> session.goClose() } }

    override fun createInitialState() = NetBirdPingState()

    fun start(endpointTag: String, publicKey: String) {
        val token = ping.open()
        updateState { NetBirdPingState(isRunning = true) }
        val handler = object : NetBirdPingHandler {
            override fun onPingResult(result: NetBirdPingResult) {
                viewModelScope.launch {
                    if (!ping.isCurrent(token)) return@launch
                    updateState {
                        if (result.error.isEmpty()) {
                            copy(lastResult = result, latencyHistory = (latencyHistory + result.latencyMs.toFloat()).takeLast(30), error = "")
                        } else {
                            copy(error = result.error)
                        }
                    }
                }
            }

            override fun onError(message: String) {
                viewModelScope.launch {
                    if (!ping.isCurrent(token)) return@launch
                    ping.discard(token)
                    updateState { copy(isRunning = false, error = message) }
                }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val session = CommandTarget.useStandaloneClient { checkNotNull(it.startNetBirdPing(endpointTag, publicKey, handler)) }
                ping.store(token, session)
            } catch (e: Exception) {
                viewModelScope.launch {
                    if (ping.isCurrent(token)) {
                        stop()
                        sendError(e)
                    }
                }
            }
        }
    }

    fun stop() {
        ping.close()
        updateState { copy(isRunning = false) }
    }

    override fun onCleared() {
        ping.close()
        super.onCleared()
    }
}
