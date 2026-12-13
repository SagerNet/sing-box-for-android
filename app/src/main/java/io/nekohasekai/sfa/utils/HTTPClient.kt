package io.nekohasekai.sfa.utils

import io.nekohasekai.libbox.newHTTPClient
import io.nekohasekai.libbox.version
import java.io.Closeable
import java.util.Locale

class HTTPClient : Closeable {
    companion object {
        val userAgent by lazy {
            var userAgent = "SFA (sing-box "
            userAgent += version()
            userAgent += "; language "
            userAgent += Locale.getDefault().toLanguageTag().replace("-", "_")
            userAgent += ")"
            userAgent
        }
    }

    private val client = checkNotNull(newHTTPClient())

    init {
        client.modernTLS()
    }

    fun getString(url: String): String {
        return checkNotNull(client.newRequest()).use { request ->
            request.setUserAgent(userAgent)
            request.setURL(url)
            checkNotNull(request.execute()).use { it.getContent() }
        }
    }

    override fun close() {
        client.use { it.goClose() }
    }
}
