package io.nekohasekai.sfa.compose.screen.tools

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.webkit.WebViewCompat
import io.nekohasekai.libbox.VPNBrowserCookie
import io.nekohasekai.libbox.VPNBrowserRequest
import io.nekohasekai.libbox.VPNBrowserResult
import io.nekohasekai.sfa.R
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VPNBrowserDialog(
    request: VPNBrowserRequest,
    onDismiss: () -> Unit,
    onResult: (VPNBrowserResult) -> Unit,
    onError: (String) -> Unit,
) {
    val missingCookieMessage = stringResource(R.string.endpoint_browser_cookie_missing)
    val browser = remember(request) {
        VPNWebViewBrowser(
            request,
            missingCookieMessage,
            onResult,
            onError,
            onDismiss,
        )
    }

    Dialog(
        onDismissRequest = browser::close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(modifier = Modifier.fillMaxSize()) {
                TopAppBar(
                    title = { Text(stringResource(R.string.endpoint_authentication)) },
                    navigationIcon = {
                        IconButton(onClick = browser::close) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.close))
                        }
                    },
                )
                AndroidView(
                    factory = { context -> FrameLayout(context).also(browser::start) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    DisposableEffect(browser) {
        onDispose(browser::dispose)
    }
}

private class VPNWebViewBrowser(
    private val request: VPNBrowserRequest,
    private val missingCookieMessage: String,
    private val onResult: (VPNBrowserResult) -> Unit,
    private val onError: (String) -> Unit,
    private val onDismiss: () -> Unit,
) {
    private data class NavigationState(
        var generation: Int = 0,
        var lastURL: String? = null,
        var loading: Boolean = false,
    )

    companion object {
        private const val FINAL_COOKIE_RETRY_COUNT = 30
        private const val COOKIE_POLL_DELAY_MILLIS = 100L
    }

    private var container: FrameLayout? = null
    private var rootWebView: WebView? = null
    private lateinit var cookieManager: CookieManager
    private val requestedNames = (request.cookies.names + request.cookies.earlyNames).toSet()
    private var finished = false
    private val profileName = "openconnect-browser-" + UUID.nameUUIDFromBytes(
        "openconnect-browser:${request.storageID}".toByteArray(Charsets.UTF_8),
    )
    private val navigationStates = linkedMapOf<WebView, NavigationState>()
    private val collectedCookies = linkedMapOf<String, VPNBrowserCookie>()
    private val observedURLs = linkedSetOf<String>()
    private val cookiePoller = object : Runnable {
        override fun run() {
            if (finished) return
            val currentURL = navigationStates.values.lastOrNull()?.lastURL ?: request.url
            if (navigationStates.values.none(NavigationState::loading)) {
                captureCookies(currentURL, rebuild = true)
            }
            if (!finished) {
                container?.postDelayed(this, COOKIE_POLL_DELAY_MILLIS)
            }
        }
    }

    fun start(viewContainer: FrameLayout) {
        if (!isSupportedBrowserURL(request.url)) {
            fail(viewContainer.context.getString(R.string.endpoint_browser_navigation_failed, request.url))
            return
        }
        container = viewContainer
        val view = WebView(viewContainer.context)
        addWebView(view)
        rootWebView = view
        if (request.hasCookies) {
            observeURL(request.url)
            prepareCookiesAndLoad(view)
        } else {
            view.loadUrl(request.url)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun addWebView(view: WebView) {
        WebViewCompat.setProfile(view, profileName)
        cookieManager = WebViewCompat.getProfile(view).cookieManager
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(view, true)
        navigationStates[view] = NavigationState()
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, navigationRequest: WebResourceRequest): Boolean = handleNavigation(view, navigationRequest.url.toString(), navigationRequest.isForMainFrame)

            @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = handleNavigation(view, url, true)

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                if (!request.hasCookies) return
                val navigation = navigationStates[view] ?: return
                if (!navigation.loading && captureCookies(navigation.lastURL)) {
                    view.stopLoading()
                    return
                }
                navigation.lastURL = url
                navigation.generation++
                navigation.loading = true
                observeURL(url)
            }

            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                if (!request.hasCookies) return
                val navigation = navigationStates[view] ?: return
                navigation.loading = false
                pollCookies(view, url, navigation.generation, 0)
            }

            override fun onReceivedError(view: WebView, navigationRequest: WebResourceRequest, error: WebResourceError) {
                super.onReceivedError(view, navigationRequest, error)
                if (navigationRequest.isForMainFrame && navigationStates.containsKey(view)) {
                    fail(view.context.getString(R.string.endpoint_browser_navigation_failed, error.description))
                }
            }

            override fun onReceivedHttpError(
                view: WebView,
                navigationRequest: WebResourceRequest,
                errorResponse: WebResourceResponse,
            ) {
                super.onReceivedHttpError(view, navigationRequest, errorResponse)
                if (navigationRequest.isForMainFrame && navigationStates.containsKey(view)) {
                    fail(
                        view.context.getString(
                            R.string.endpoint_browser_navigation_failed,
                            "${errorResponse.statusCode} ${errorResponse.reasonPhrase}",
                        ),
                    )
                }
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                if (navigationStates.containsKey(view)) {
                    fail(view.context.getString(R.string.endpoint_browser_navigation_failed, error.toString()))
                }
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (navigationStates.containsKey(view)) {
                    fail(view.context.getString(R.string.endpoint_browser_navigation_failed, detail.toString()))
                }
                return true
            }

            @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
            override fun onReceivedError(view: WebView, errorCode: Int, description: String, failingUrl: String) {
                super.onReceivedError(view, errorCode, description, failingUrl)
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M && navigationStates.containsKey(view)) {
                    fail(view.context.getString(R.string.endpoint_browser_navigation_failed, description))
                }
            }
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                if (finished || view !in navigationStates) return false
                val transport = resultMsg.obj as WebView.WebViewTransport
                val childView = WebView(view.context)
                addWebView(childView)
                childView.requestFocus()
                transport.webView = childView
                resultMsg.sendToTarget()
                return true
            }

            override fun onCloseWindow(window: WebView) {
                if (window === rootWebView) {
                    close()
                } else {
                    removeWebView(window)
                }
            }
        }
        container?.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    fun close() {
        if (finished) return
        finished = true
        onDismiss()
    }

    fun dispose() {
        finished = true
        container?.removeCallbacks(cookiePoller)
        for (view in navigationStates.keys.toList()) {
            removeWebView(view)
        }
        if (rootWebView != null) cookieManager.flush()
        rootWebView = null
        container = null
    }

    private fun removeWebView(view: WebView) {
        if (navigationStates.remove(view) == null) return
        container?.removeView(view)
        view.stopLoading()
        view.removeAllViews()
        view.destroy()
    }

    private fun prepareCookiesAndLoad(view: WebView) {
        val cookieURLs = listOf(request.url, request.cookies.finalURL).filter(::isHTTPURL).distinct()
        val expirationRequests = cookieURLs.flatMap { url ->
            requestedNames.map { name -> url to "$name=; Max-Age=0; Path=/" }
        }
        if (expirationRequests.isEmpty()) {
            loadCookieLogin(view)
            return
        }
        var remainingRequests = expirationRequests.size
        for ((url, cookie) in expirationRequests) {
            cookieManager.setCookie(url, cookie) {
                if (!finished) {
                    remainingRequests--
                    if (remainingRequests == 0) {
                        cookieManager.flush()
                        loadCookieLogin(view)
                    }
                }
            }
        }
    }

    private fun loadCookieLogin(view: WebView) {
        view.post(cookiePoller)
        view.loadUrl(request.url)
    }

    private fun isSupportedBrowserURL(url: String): Boolean {
        val parsedURL = Uri.parse(url)
        return parsedURL.scheme.equals("data", ignoreCase = true) || isHTTPURL(url)
    }

    private fun isHTTPURL(url: String): Boolean {
        val parsedURL = Uri.parse(url)
        return (parsedURL.scheme.equals("http", ignoreCase = true) || parsedURL.scheme.equals("https", ignoreCase = true)) &&
            parsedURL.host != null
    }

    private fun handleNavigation(view: WebView, url: String, isForMainFrame: Boolean): Boolean {
        if (finished) return true
        val navigation = navigationStates[view] ?: return true
        if (!isForMainFrame) return !isAllowedNavigationURL(url)
        if (request.hasCookies && !navigation.loading && captureCookies(navigation.lastURL)) {
            view.stopLoading()
            return true
        }
        if (request.hasCallback && request.callback.prefixes.any(url::startsWith)) {
            view.stopLoading()
            complete(VPNBrowserResult(url, emptyList(), emptyList()))
            return true
        }
        if (!isAllowedNavigationURL(url)) {
            view.stopLoading()
            fail(view.context.getString(R.string.endpoint_browser_navigation_failed, url))
            return true
        }
        if (request.hasCookies) observeURL(url)
        return false
    }

    private fun pollCookies(view: WebView, url: String, generation: Int, attempt: Int) {
        if (finished || navigationStates[view]?.generation != generation) return
        val reachedFinalURL = url == request.cookies.finalURL
        if (captureCookies(url, reachedFinalURL)) return
        if (collectedCookies.isNotEmpty() && reachedFinalURL) {
            complete(VPNBrowserResult(url, collectedCookies.values.toList(), emptyList()))
            return
        }
        if (reachedFinalURL && attempt >= FINAL_COOKIE_RETRY_COUNT) {
            fail(missingCookieMessage)
            return
        }
        if (!reachedFinalURL) return
        view.postDelayed(
            { pollCookies(view, url, generation, attempt + 1) },
            COOKIE_POLL_DELAY_MILLIS,
        )
    }

    private fun complete(result: VPNBrowserResult) {
        if (finished) return
        finished = true
        onResult(result)
    }

    private fun captureCookies(url: String?, rebuild: Boolean = false): Boolean {
        if (url.isNullOrEmpty()) return false
        val cookies = if (rebuild) {
            buildList {
                val snapshotURLs = linkedSetOf(url)
                snapshotURLs.addAll(observedURLs.toList().asReversed())
                for (snapshotURL in snapshotURLs) {
                    addAll(requestedCookies(snapshotURL))
                }
            }
        } else {
            requestedCookies(url)
        }
        for (name in request.cookies.earlyNames) {
            val cookie = cookies.firstOrNull { it.name == name } ?: continue
            complete(VPNBrowserResult("", listOf(cookie), emptyList()))
            return true
        }
        if (rebuild) collectedCookies.clear()
        for (name in request.cookies.names) {
            val cookie = cookies.firstOrNull { it.name == name } ?: continue
            collectedCookies[name] = cookie
        }
        return false
    }

    private fun requestedCookies(url: String): List<VPNBrowserCookie> {
        return cookieManager.getCookie(url)
            .orEmpty()
            .split(';')
            .mapNotNull { entry ->
                val separator = entry.indexOf('=')
                if (separator <= 0 || separator == entry.lastIndex) return@mapNotNull null
                val name = entry.substring(0, separator).trim()
                if (name !in requestedNames) return@mapNotNull null
                VPNBrowserCookie(name, entry.substring(separator + 1))
            }
    }

    private fun observeURL(url: String) {
        if (!isHTTPURL(url)) return
        observedURLs.remove(url)
        observedURLs.add(url)
    }

    private fun isAllowedNavigationURL(url: String): Boolean {
        val parsedURL = Uri.parse(url)
        return when (parsedURL.scheme?.lowercase()) {
            "http", "https" -> parsedURL.host != null
            "data", "about", "blob" -> true
            else -> false
        }
    }

    private fun fail(message: String) {
        if (finished) return
        finished = true
        onError(message)
    }
}
