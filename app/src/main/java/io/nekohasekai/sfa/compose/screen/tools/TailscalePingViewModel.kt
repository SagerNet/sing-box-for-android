package io.nekohasekai.sfa.compose.screen.tools

import androidx.lifecycle.viewModelScope
import io.nekohasekai.libbox.TailscalePingHandler
import io.nekohasekai.libbox.TailscalePingResult
import io.nekohasekai.libbox.TailscalePingSession
import io.nekohasekai.sfa.compose.base.BaseViewModel
import io.nekohasekai.sfa.utils.CommandTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class TailscalePingState(
    val isRunning: Boolean = false,
    val hasResult: Boolean = false,
    val latencyMs: Double = 0.0,
    val isDirect: Boolean = false,
    val derpRegionCode: String = "",
    val endpoint: String = "",
    val peerRelay: String = "",
    val error: String = "",
    val latencyHistory: List<Float> = emptyList(),
)

class TailscalePingViewModel : BaseViewModel<TailscalePingState, Nothing>() {
    private val maxHistorySize = 30

    @Volatile
    private var pingSession: TailscalePingSession? = null

    override fun createInitialState() = TailscalePingState()

    fun startPing(endpointTag: String, peerIP: String) {
        updateState {
            copy(
                isRunning = true,
                hasResult = false,
                error = "",
                latencyHistory = emptyList(),
            )
        }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val session =
                    CommandTarget.useStandaloneClient {
                        it.startTailscalePing(
                            endpointTag,
                            peerIP,
                            object : TailscalePingHandler {
                                override fun onPingResult(result: TailscalePingResult) {
                                    viewModelScope.launch {
                                        if (!currentState.isRunning) return@launch
                                        if (result.error.isNotEmpty()) {
                                            updateState { copy(error = result.error) }
                                            return@launch
                                        }
                                        val newHistory = currentState.latencyHistory.toMutableList()
                                        newHistory.add(result.latencyMs.toFloat())
                                        if (newHistory.size > maxHistorySize) {
                                            newHistory.removeFirstOrNull()
                                        }
                                        updateState {
                                            copy(
                                                hasResult = true,
                                                latencyMs = result.latencyMs,
                                                isDirect = result.isDirect,
                                                derpRegionCode = result.derpRegionCode,
                                                endpoint = result.endpoint,
                                                peerRelay = result.peerRelay,
                                                error = "",
                                                latencyHistory = newHistory,
                                            )
                                        }
                                    }
                                }

                                override fun onError(message: String) {
                                    viewModelScope.launch {
                                        if (!currentState.isRunning) return@launch
                                        updateState { copy(isRunning = false) }
                                        val current = pingSession
                                        pingSession = null
                                        runCatching { current?.use { it.goClose() } }
                                    }
                                }
                            },
                        )
                    }
                if (!currentState.isRunning) {
                    runCatching { session?.use { it.goClose() } }
                    return@launch
                }
                pingSession = session
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    if (!currentState.isRunning) return@withContext
                    updateState { copy(isRunning = false) }
                    val current = pingSession
                    pingSession = null
                    runCatching { current?.use { it.goClose() } }
                }
            }
        }
    }

    fun stopPing() {
        val current = pingSession
        pingSession = null
        runCatching { current?.use { it.goClose() } }
        updateState { copy(isRunning = false) }
    }

    override fun onCleared() {
        super.onCleared()
        stopPing()
    }
}
