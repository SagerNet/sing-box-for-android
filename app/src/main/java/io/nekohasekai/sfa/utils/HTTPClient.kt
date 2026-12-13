package io.nekohasekai.sfa.utils

import io.nekohasekai.libbox.newHTTPClient
import io.nekohasekai.libbox.version
import io.nekohasekai.sfa.Application
import java.io.Closeable

class HTTPClient : Closeable {
    companion object {
        private val coreVersion by lazy { version() }

        val userAgent: String
            get() {
                var userAgent = "SFA (sing-box "
                userAgent += coreVersion
                userAgent += "; language "
                userAgent += AppLanguage.primaryLocaleTag(Application.application).replace("-", "_")
                userAgent += ")"
                return userAgent
            }
    }

    private val client = checkNotNull(newHTTPClient())

    init {
        client.modernTLS()
    }

    fun getString(url: String): String = checkNotNull(client.newRequest()).use { request ->
        request.setUserAgent(userAgent)
        request.setURL(url)
        checkNotNull(request.execute()).use { it.getContent() }
    }

    override fun close() {
        client.use { it.goClose() }
    }
}
