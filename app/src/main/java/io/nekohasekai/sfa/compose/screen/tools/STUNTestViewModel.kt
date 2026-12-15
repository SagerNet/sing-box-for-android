package io.nekohasekai.sfa.compose.screen.tools

import androidx.lifecycle.viewModelScope
import io.nekohasekai.libbox.STUNDefaultServer
import io.nekohasekai.libbox.STUNPhaseDone
import io.nekohasekai.libbox.STUNTestHandler
import io.nekohasekai.libbox.STUNTestProgress
import io.nekohasekai.libbox.STUNTestResult
import io.nekohasekai.libbox.STUNTestSession
import io.nekohasekai.libbox.newSTUNTest
import io.nekohasekai.sfa.compose.base.BaseViewModel
import io.nekohasekai.sfa.utils.CommandTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class STUNTestState(
    val phase: Int = -1,
    val externalAddr: String = "",
    val latencyMs: Int = 0,
    val natMapping: Int = 0,
    val natFiltering: Int = 0,
    val natTypeSupported: Boolean = false,
    val isRunning: Boolean = false,
    val server: String = STUNDefaultServer,
    val selectedOutbound: String = "",
)

class STUNTestViewModel : BaseViewModel<STUNTestState, Nothing>() {
    @Volatile
    private var standaloneTest: io.nekohasekai.libbox.STUNTest? = null

    @Volatile
    private var stunSession: STUNTestSession? = null

    override fun createInitialState() = STUNTestState()

    fun updateServer(server: String) {
        updateState { copy(server = server) }
    }

    fun selectOutbound(tag: String) {
        updateState { copy(selectedOutbound = tag) }
    }

    fun onVpnDisconnected() {
        cancelTest()
        updateState { copy(selectedOutbound = "") }
    }

    fun startTest(vpnRunning: Boolean) {
        updateState {
            copy(
                phase = -1,
                externalAddr = "",
                latencyMs = 0,
                natMapping = 0,
                natFiltering = 0,
                natTypeSupported = false,
                isRunning = true,
            )
        }

        val server = currentState.server
        val outboundTag = currentState.selectedOutbound
        val handler = createHandler()

        if (vpnRunning) {
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val session =
                        CommandTarget.useStandaloneClient {
                            it.startSTUNTest(server, outboundTag, handler)
                        }
                    if (!currentState.isRunning) {
                        runCatching { session?.use { it.goClose() } }
                        return@launch
                    }
                    stunSession = session
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        if (!currentState.isRunning) return@withContext
                        updateState { copy(isRunning = false) }
                        val currentSession = stunSession
                        stunSession = null
                        runCatching { currentSession?.use { it.goClose() } }
                        sendError(e)
                    }
                }
            }
        } else {
            val test = checkNotNull(newSTUNTest())
            standaloneTest = test
            launch {
                withContext(Dispatchers.IO) {
                    if (standaloneTest !== test) return@withContext
                    try {
                        test.start(server, handler)
                    } catch (e: IllegalStateException) {
                        if (standaloneTest === test) throw e
                    }
                }
            }
        }
    }

    fun cancelTest() {
        val currentSession = stunSession
        stunSession = null
        runCatching { currentSession?.use { it.goClose() } }
        val currentTest = standaloneTest
        standaloneTest = null
        runCatching { currentTest?.use { it.cancel() } }
        updateState { copy(isRunning = false) }
    }

    override fun onCleared() {
        cancelTest()
        super.onCleared()
    }

    private fun createHandler(): STUNTestHandler {
        return object : STUNTestHandler {
            override fun onProgress(progress: STUNTestProgress) {
                viewModelScope.launch {
                    if (!currentState.isRunning) return@launch
                    updateState {
                        copy(
                            phase = progress.phase,
                            externalAddr = progress.externalAddr,
                            latencyMs = progress.latencyMs,
                            natMapping = progress.natMapping,
                            natFiltering = progress.natFiltering,
                        )
                    }
                }
            }

            override fun onResult(result: STUNTestResult) {
                viewModelScope.launch {
                    if (!currentState.isRunning) return@launch
                    updateState {
                        copy(
                            phase = STUNPhaseDone,
                            isRunning = false,
                            externalAddr = result.externalAddr,
                            latencyMs = result.latencyMs,
                            natMapping = result.natMapping,
                            natFiltering = result.natFiltering,
                            natTypeSupported = result.natTypeSupported,
                        )
                    }
                    val currentTest = standaloneTest
                    standaloneTest = null
                    runCatching { currentTest?.use { it.cancel() } }
                    val currentSession = stunSession
                    stunSession = null
                    runCatching { currentSession?.use { it.goClose() } }
                }
            }

            override fun onError(message: String) {
                viewModelScope.launch {
                    if (!currentState.isRunning) return@launch
                    updateState { copy(isRunning = false) }
                    val currentTest = standaloneTest
                    standaloneTest = null
                    runCatching { currentTest?.use { it.cancel() } }
                    val currentSession = stunSession
                    stunSession = null
                    runCatching { currentSession?.use { it.goClose() } }
                    if (message.isNotEmpty()) {
                        sendErrorMessage(message)
                    }
                }
            }
        }
    }
}
