package io.nekohasekai.sfa.compose.model

import io.nekohasekai.libbox.ConnectionStateActive
import io.nekohasekai.libbox.ConnectionStateAll
import io.nekohasekai.libbox.ConnectionStateClosed

enum class ConnectionStateFilter(val libboxValue: Int) {
    All(ConnectionStateAll.toInt()),
    Active(ConnectionStateActive.toInt()),
    Closed(ConnectionStateClosed.toInt()),
}

enum class ConnectionSort {
    ByDate,
    ByTraffic,
    ByTrafficTotal,
}
