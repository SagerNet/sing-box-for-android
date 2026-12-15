package io.nekohasekai.sfa.compose.screen.usbip

import androidx.lifecycle.viewModelScope
import io.nekohasekai.libbox.USBIPServerStatus
import io.nekohasekai.libbox.USBIPServerStatusHandler
import io.nekohasekai.libbox.USBIPServerStatusSubscription
import io.nekohasekai.libbox.USBIPServerStatusUpdate
import io.nekohasekai.libbox.USBSharedDevice
import io.nekohasekai.sfa.compose.base.BaseViewModel
import io.nekohasekai.sfa.utils.CommandTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

data class UsbSharedInterfaceData(
    val interfaceClass: Int,
    val interfaceSubClass: Int,
    val interfaceProtocol: Int,
)

data class UsbSharedDeviceData(
    val busId: String,
    val stableId: String,
    val backend: Int,
    val state: Int,
    val deviceId: String,
    val busNum: Int,
    val devNum: Int,
    val speed: Int,
    val vendorId: Int,
    val productId: Int,
    val bcdDevice: Int,
    val deviceClass: Int,
    val deviceSubClass: Int,
    val deviceProtocol: Int,
    val configurationValue: Int,
    val numConfigurations: Int,
    val serial: String,
    val product: String,
    val interfaces: List<UsbSharedInterfaceData>,
) {
    val key: String get() = stableId.ifEmpty { busId }
}

data class UsbipServerData(
    val serverTag: String,
    val readOnly: Boolean,
    val devices: List<UsbSharedDeviceData>,
)

data class USBIPStatusState(
    val servers: List<UsbipServerData> = emptyList(),
    val isSubscribed: Boolean = false,
)

class USBIPStatusViewModel : BaseViewModel<USBIPStatusState, Nothing>() {
    companion object {
        private const val MIN_API_VERSION_USBIP = 2
    }

    @Volatile
    private var subscription: USBIPServerStatusSubscription? = null

    override fun createInitialState() = USBIPStatusState()

    fun subscribe() {
        if (currentState.isSubscribed) return
        updateState { copy(isSubscribed = true) }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val session = CommandTarget.useStandaloneClient { client ->
                    if (client.getAPIVersion() < MIN_API_VERSION_USBIP) {
                        viewModelScope.launch {
                            updateState { copy(servers = emptyList(), isSubscribed = false) }
                            subscription = null
                        }
                        return@launch
                    }
                    client.subscribeUSBIPServerStatus(
                        object : USBIPServerStatusHandler {
                            override fun onStatusUpdate(status: USBIPServerStatusUpdate) {
                                val servers = convertUpdate(status)
                                viewModelScope.launch {
                                    if (!currentState.isSubscribed) return@launch
                                    updateState { copy(servers = servers) }
                                }
                            }

                            override fun onError(message: String) {
                                viewModelScope.launch {
                                    if (!currentState.isSubscribed) return@launch
                                    updateState { copy(servers = emptyList(), isSubscribed = false) }
                                    val current = subscription
                                    subscription = null
                                    runCatching { current?.use { it.goClose() } }
                                    sendErrorMessage(message)
                                }
                            }
                        },
                    )
                }
                if (!currentState.isSubscribed) {
                    runCatching { session?.use { it.goClose() } }
                    return@launch
                }
                subscription = session
            } catch (_: Exception) {
                viewModelScope.launch {
                    updateState { copy(servers = emptyList(), isSubscribed = false) }
                    val current = subscription
                    subscription = null
                    runCatching { current?.use { it.goClose() } }
                }
            }
        }
    }

    fun cancel() {
        val current = subscription
        subscription = null
        runCatching { current?.use { it.goClose() } }
        updateState { copy(servers = emptyList(), isSubscribed = false) }
    }

    fun server(tag: String): UsbipServerData? = currentState.servers.firstOrNull { it.serverTag == tag }

    override fun onCleared() {
        cancel()
        super.onCleared()
    }

    private fun convertUpdate(status: USBIPServerStatusUpdate): List<UsbipServerData> = status.servers.map(::convertServer)

    private fun convertServer(server: USBIPServerStatus): UsbipServerData = UsbipServerData(
        serverTag = server.serverTag,
        readOnly = server.readOnly,
        devices = server.devices.map(::convertDevice),
    )

    private fun convertDevice(device: USBSharedDevice): UsbSharedDeviceData = UsbSharedDeviceData(
        busId = device.busID,
        stableId = device.stableID,
        backend = device.backend,
        state = device.state,
        deviceId = device.deviceID,
        busNum = device.busNum,
        devNum = device.devNum,
        speed = device.speed,
        vendorId = device.vendorID,
        productId = device.productID,
        bcdDevice = device.bcdDevice,
        deviceClass = device.deviceClass,
        deviceSubClass = device.deviceSubClass,
        deviceProtocol = device.deviceProtocol,
        configurationValue = device.configurationValue,
        numConfigurations = device.numConfigurations,
        serial = device.serial,
        product = device.product,
        interfaces = device.interfaces.map { iface ->
            UsbSharedInterfaceData(
                interfaceClass = iface.interfaceClass,
                interfaceSubClass = iface.interfaceSubClass,
                interfaceProtocol = iface.interfaceProtocol,
            )
        },
    )
}
