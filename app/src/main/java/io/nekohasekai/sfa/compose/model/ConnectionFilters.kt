package io.nekohasekai.sfa.compose.model

import io.nekohasekai.libbox.ConnectionSortByDate
import io.nekohasekai.libbox.ConnectionSortByTraffic
import io.nekohasekai.libbox.ConnectionSortByTrafficTotal
import io.nekohasekai.libbox.ConnectionStateActive
import io.nekohasekai.libbox.ConnectionStateAll
import io.nekohasekai.libbox.ConnectionStateClosed

enum class ConnectionStateFilter(val libboxValue: Int) {
    All(ConnectionStateAll.toInt()),
    Active(ConnectionStateActive.toInt()),
    Closed(ConnectionStateClosed.toInt()),
}

enum class ConnectionSort(val libboxValue: Int) {
    ByDate(ConnectionSortByDate.toInt()),
    ByTraffic(ConnectionSortByTraffic.toInt()),
    ByTrafficTotal(ConnectionSortByTrafficTotal.toInt()),
}
