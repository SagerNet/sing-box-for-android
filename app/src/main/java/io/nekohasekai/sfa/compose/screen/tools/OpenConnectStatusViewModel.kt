package io.nekohasekai.sfa.compose.screen.tools

import androidx.lifecycle.viewModelScope
import io.nekohasekai.libbox.OpenConnectStatusHandler
import io.nekohasekai.libbox.OpenConnectStatusSubscription
import io.nekohasekai.libbox.OpenConnectStatusUpdate
import io.nekohasekai.libbox.newOpenConnectAuthFormResponse
import io.nekohasekai.libbox.newOpenConnectBrowserAuthResponse
import io.nekohasekai.libbox.newOpenConnectBrowserResult
import io.nekohasekai.libbox.newOpenConnectFormValues
import io.nekohasekai.sfa.compose.base.BaseViewModel
import io.nekohasekai.sfa.utils.CommandTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class OpenConnectAuthFormChoiceData(
    val value: String,
    val label: String,
)

data class OpenConnectAuthFormFieldData(
    val submissionKey: String,
    val name: String,
    val label: String,
    val kind: String,
    val value: String,
    val options: List<OpenConnectAuthFormChoiceData>,
)

data class OpenConnectAuthFormData(
    val fields: List<OpenConnectAuthFormFieldData>,
)

enum class OpenConnectBrowserCompletionMode {
    COOKIE,
    HEADER,
    CALLBACK,
    INVALID,
}

data class OpenConnectBrowserRequestData(
    val url: String,
    val finalURL: String,
    val cacheID: String,
    val cookieNames: List<String>,
    val earlyCookieNames: List<String>,
    val headerNames: List<String>,
    val callbackURLPrefixes: List<String>,
) {
    val completionMode: OpenConnectBrowserCompletionMode
        get() {
            val callbackValid = callbackURLPrefixes.isNotEmpty() && callbackURLPrefixes.all(String::isNotEmpty) &&
                callbackURLPrefixes.toSet().size == callbackURLPrefixes.size
            val cookieNamesValid = cookieNames.isNotEmpty() && cookieNames.all(String::isNotEmpty) &&
                cookieNames.toSet().size == cookieNames.size
            val earlyCookieNamesValid = earlyCookieNames.all(String::isNotEmpty) &&
                earlyCookieNames.toSet().size == earlyCookieNames.size &&
                cookieNames.toSet().intersect(earlyCookieNames.toSet()).isEmpty()
            val headerNamesValid = headerNames.isNotEmpty() && headerNames.all(String::isNotEmpty) &&
                headerNames.map(String::lowercase).toSet().size == headerNames.size
            return when {
                callbackValid && finalURL.isEmpty() && cookieNames.isEmpty() && earlyCookieNames.isEmpty() && headerNames.isEmpty() -> OpenConnectBrowserCompletionMode.CALLBACK
                callbackURLPrefixes.isEmpty() && finalURL.isNotEmpty() && cookieNamesValid && earlyCookieNamesValid && headerNames.isEmpty() -> OpenConnectBrowserCompletionMode.COOKIE
                callbackURLPrefixes.isEmpty() && finalURL.isEmpty() && cookieNames.isEmpty() && earlyCookieNames.isEmpty() && headerNamesValid -> OpenConnectBrowserCompletionMode.HEADER
                else -> OpenConnectBrowserCompletionMode.INVALID
            }
        }
}

data class OpenConnectAuthChallengeData(
    val id: String,
    val banner: String,
    val message: String,
    val error: String,
    val form: OpenConnectAuthFormData?,
    val browser: OpenConnectBrowserRequestData?,
)

data class OpenConnectBrowserCookieData(
    val name: String,
    val value: String,
)

data class OpenConnectBrowserResultData(
    val finalURL: String,
    val cookies: List<OpenConnectBrowserCookieData>,
)

data class OpenConnectTunnelInfoData(
    val server: String,
    val flavor: String,
    val transport: String,
    val ipv4: List<String>,
    val ipv6: List<String>,
    val dns: List<String>,
    val mtu: Int,
    val connectedSince: Long,
)

data class OpenConnectEndpointData(
    val endpointTag: String,
    val state: String,
    val stateText: String,
    val authChallenge: OpenConnectAuthChallengeData?,
    val error: String,
    val tunnelInfo: OpenConnectTunnelInfoData?,
)

data class OpenConnectStatusState(
    val endpoints: List<OpenConnectEndpointData> = emptyList(),
    val isSubscribed: Boolean = false,
)

class OpenConnectStatusViewModel : BaseViewModel<OpenConnectStatusState, Nothing>() {
    companion object {
        private const val MIN_API_VERSION_OPENCONNECT = 3
    }

    @Volatile
    private var subscription: OpenConnectStatusSubscription? = null

    override fun createInitialState() = OpenConnectStatusState()

    fun subscribe() {
        if (currentState.isSubscribed) return
        updateState { copy(isSubscribed = true) }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val client = CommandTarget.standaloneClient()
                val apiVersion = client.getAPIVersion()
                if (apiVersion < MIN_API_VERSION_OPENCONNECT) {
                    viewModelScope.launch {
                        updateState { copy(endpoints = emptyList(), isSubscribed = false) }
                        subscription = null
                    }
                    return@launch
                }
                val session =
                    client.subscribeOpenConnectStatus(
                        object : OpenConnectStatusHandler {
                            override fun onStatusUpdate(status: OpenConnectStatusUpdate) {
                                val endpoints = convertUpdate(status)
                                viewModelScope.launch {
                                    if (!currentState.isSubscribed) return@launch
                                    updateState { copy(endpoints = endpoints) }
                                }
                            }

                            override fun onError(message: String) {
                                viewModelScope.launch {
                                    if (!currentState.isSubscribed) return@launch
                                    updateState { copy(endpoints = emptyList(), isSubscribed = false) }
                                    val current = subscription
                                    subscription = null
                                    runCatching { current?.use { it.goClose() } }
                                    sendErrorMessage(message)
                                }
                            }
                        },
                    )
                if (!currentState.isSubscribed) {
                    runCatching { session?.use { it.goClose() } }
                    return@launch
                }
                subscription = session
            } catch (_: Exception) {
                viewModelScope.launch {
                    updateState { copy(endpoints = emptyList(), isSubscribed = false) }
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
        updateState { copy(endpoints = emptyList(), isSubscribed = false) }
    }

    fun endpoint(tag: String): OpenConnectEndpointData? = currentState.endpoints.firstOrNull { it.endpointTag == tag }

    suspend fun submitAuthFormResponse(endpointTag: String, challengeID: String, values: Map<String, String>): String? = withContext(Dispatchers.IO) {
        try {
            checkNotNull(newOpenConnectFormValues()).use { formValues ->
                for ((key, value) in values) {
                    formValues.add(key, value)
                }
                checkNotNull(newOpenConnectAuthFormResponse(formValues)).use { response ->
                    CommandTarget.standaloneClient().submitOpenConnectAuthResponse(endpointTag, challengeID, response)
                }
            }
            null
        } catch (e: Exception) {
            e.message ?: "submit auth form failed"
        }
    }

    fun submitBrowserResponse(endpointTag: String, challengeID: String, result: OpenConnectBrowserResultData) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                checkNotNull(newOpenConnectBrowserResult(result.finalURL)).use { browserResult ->
                    for (cookie in result.cookies) {
                        browserResult.addCookie(cookie.name, cookie.value)
                    }
                    checkNotNull(newOpenConnectBrowserAuthResponse(browserResult)).use { response ->
                        CommandTarget.standaloneClient().submitOpenConnectAuthResponse(endpointTag, challengeID, response)
                    }
                }
            } catch (exception: Exception) {
                sendErrorMessage(exception.message ?: "submit browser authentication result failed")
            }
        }
    }

    fun cancelAuthChallenge(endpointTag: String, challengeID: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                CommandTarget.standaloneClient().cancelOpenConnectAuthChallenge(endpointTag, challengeID)
            } catch (exception: Exception) {
                sendErrorMessage(exception.message ?: "cancel authentication failed")
            }
        }
    }

    override fun onCleared() {
        cancel()
        super.onCleared()
    }

    private fun convertUpdate(status: OpenConnectStatusUpdate): List<OpenConnectEndpointData> = status.endpoints.map(::convertEndpoint)

    private fun convertEndpoint(
        endpoint: io.nekohasekai.libbox.OpenConnectEndpointStatus,
    ): OpenConnectEndpointData = OpenConnectEndpointData(
        endpointTag = endpoint.endpointTag,
        state = endpoint.state,
        stateText = endpoint.stateText,
        authChallenge = if (endpoint.hasAuthChallenge) convertAuthChallenge(endpoint.authChallenge) else null,
        error = endpoint.error,
        tunnelInfo = if (endpoint.hasTunnelInfo) convertTunnelInfo(endpoint.tunnelInfo) else null,
    )

    private fun convertAuthChallenge(
        challenge: io.nekohasekai.libbox.OpenConnectAuthChallenge,
    ): OpenConnectAuthChallengeData = OpenConnectAuthChallengeData(
        id = challenge.id,
        banner = challenge.banner,
        message = challenge.message,
        error = challenge.error,
        form = if (challenge.hasForm) {
            OpenConnectAuthFormData(
                challenge.form.fields.map { field ->
                    OpenConnectAuthFormFieldData(
                        submissionKey = field.submissionKey,
                        name = field.name,
                        label = field.label,
                        kind = field.kind,
                        value = field.value,
                        options = field.options.map { option ->
                            OpenConnectAuthFormChoiceData(value = option.value, label = option.label)
                        },
                    )
                },
            )
        } else {
            null
        },
        browser = if (challenge.hasBrowser) {
            val browser = challenge.browser
            OpenConnectBrowserRequestData(
                url = browser.url,
                finalURL = browser.finalURL,
                cacheID = browser.cacheID,
                cookieNames = browser.cookieNames,
                earlyCookieNames = browser.earlyCookieNames,
                headerNames = browser.headerNames,
                callbackURLPrefixes = browser.callbackURLPrefixes,
            )
        } else {
            null
        },
    )

    private fun convertTunnelInfo(
        info: io.nekohasekai.libbox.OpenConnectTunnelInfo,
    ): OpenConnectTunnelInfoData = OpenConnectTunnelInfoData(
        server = info.server,
        flavor = info.flavor,
        transport = info.transport,
        ipv4 = info.iPv4,
        ipv6 = info.iPv6,
        dns = info.dns,
        mtu = info.mtu,
        connectedSince = info.connectedSince,
    )
}
