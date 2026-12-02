package com.wtube.lite.web

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ServiceWorkerClientCompat
import androidx.webkit.ServiceWorkerControllerCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.wtube.lite.BuildConfig
import com.wtube.lite.adblock.AdblockRustEngine
import com.wtube.lite.adblock.FilterListRepository
import com.wtube.lite.adblock.YouTubeAdGuardScript
import com.wtube.lite.config.EffectiveMode
import com.wtube.lite.config.LiteConfig
import com.wtube.lite.config.UserAgentProfile
import com.wtube.lite.ui.BrowserUiState
import java.io.ByteArrayInputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Controls Android System WebView paired with native adblock-rust filtering
 * and document_start YouTube player JSON ad-stripping.
 */
class LiteWebViewController(
    private val context: Context,
    private val liteConfig: LiteConfig,
    private val filterRepository: FilterListRepository,
    initialMode: EffectiveMode,
    private val onCustomFullscreenChanged: (View?, WebChromeClient.CustomViewCallback?) -> Unit
) {
    private val _uiState = MutableStateFlow<BrowserUiState>(BrowserUiState.Loading())
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    private val _effectiveMode = MutableStateFlow(initialMode)
    val effectiveMode: StateFlow<EffectiveMode> = _effectiveMode.asStateFlow()

    private val _currentUrl = MutableStateFlow(LiteConfig.targetUrlFor(initialMode))
    val currentUrl: StateFlow<String> = _currentUrl.asStateFlow()

    private var webView: WebView? = null
    private var adblockEngine: AdblockRustEngine? = null
    private var hasPendingError = false
    private var firstLoadCompleted = false
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    @SuppressLint("SetJavaScriptEnabled")
    fun attach(targetWebView: WebView) {
        webView = targetWebView
        adblockEngine = filterRepository.ensureInitialized()

        targetWebView.setBackgroundColor(Color.parseColor("#09090B"))
        targetWebView.isFocusable = true
        targetWebView.isFocusableInTouchMode = true

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(targetWebView, true)

        applyWebSettings(targetWebView, _effectiveMode.value)
        installDocumentStartGuard(targetWebView)
        installServiceWorkerFilter()

        targetWebView.webViewClient = createWebViewClient()
        targetWebView.webChromeClient = createWebChromeClient()
    }

    private fun installServiceWorkerFilter() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE)) return
        ServiceWorkerControllerCompat.getInstance().setServiceWorkerClient(
            object : ServiceWorkerClientCompat() {
                override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
                    return interceptWithAdblock(request)
                }
            }
        )
    }

    fun loadHomeUrl() {
        val target = LiteConfig.targetUrlFor(_effectiveMode.value)
        hasPendingError = false
        _uiState.value = BrowserUiState.Loading(progressPercent = 15)
        webView?.loadUrl(target)
    }

    fun reload(bypassCache: Boolean = false) {
        val wv = webView ?: return
        hasPendingError = false
        _uiState.value = BrowserUiState.Loading(progressPercent = 20)
        if (bypassCache) {
            wv.clearCache(true)
        }
        if (wv.url.isNullOrBlank()) {
            wv.loadUrl(LiteConfig.targetUrlFor(_effectiveMode.value))
        } else {
            wv.reload()
        }
    }

    fun switchEffectiveMode(newMode: EffectiveMode) {
        if (_effectiveMode.value == newMode) return
        _effectiveMode.value = newMode
        firstLoadCompleted = false
        hasPendingError = false
        exitHtml5Fullscreen()
        _currentUrl.value = LiteConfig.targetUrlFor(newMode)
        webView?.let { wv ->
            applyWebSettings(wv, newMode)
            loadHomeUrl()
        }
    }

    fun applyUserAgentProfile(profile: UserAgentProfile) {
        liteConfig.activeUserAgentProfile = profile
        if (_effectiveMode.value == EffectiveMode.TV) {
            webView?.let { wv ->
                applyWebSettings(wv, EffectiveMode.TV)
                loadHomeUrl()
            }
        }
    }

    fun clearCachesOnly() {
        webView?.clearCache(true)
    }

    fun clearSessionAndSignOut() {
        webView?.clearCache(true)
        webView?.clearHistory()
        WebStorage.getInstance().deleteAllData()
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
    }

    fun getWebViewVersionLabel(): String {
        val pkg = WebViewCompat.getCurrentWebViewPackage(context)
        return pkg?.versionName ?: "Sistema"
    }

    fun onResume() {
        webView?.onResume()
        webView?.resumeTimers()
    }

    fun onPause() {
        CookieManager.getInstance().flush()
        webView?.onPause()
    }

    fun destroy() {
        customViewCallback = null
        webView?.apply {
            stopLoading()
            destroy()
        }
        webView = null
    }

    fun canGoBack(): Boolean = webView?.canGoBack() == true

    fun goBack() {
        webView?.goBack()
    }

    fun isInHtml5Fullscreen(): Boolean = customViewCallback != null

    fun exitHtml5Fullscreen() {
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        onCustomFullscreenChanged(null, null)
    }

    fun isOnHomeScreen(): Boolean =
        LiteConfig.isHomeScreenUrl(webView?.url ?: _currentUrl.value, _effectiveMode.value)

    fun isInExternalWebFlow(): Boolean =
        LiteConfig.isExternalWebFlowUrl(webView?.url ?: _currentUrl.value, _effectiveMode.value)

    fun showOfflineError(reason: String, failingUrl: String? = _currentUrl.value) {
        hasPendingError = true
        _uiState.value = BrowserUiState.OfflineError(reason = reason, failingUrl = failingUrl)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun applyWebSettings(wv: WebView, mode: EffectiveMode) {
        val s = wv.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.databaseEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.textZoom = 100
        s.setSupportZoom(false)
        s.builtInZoomControls = false
        s.displayZoomControls = false
        s.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        s.cacheMode = WebSettings.LOAD_DEFAULT

        if (mode == EffectiveMode.TV) {
            s.userAgentString = liteConfig.activeUserAgentProfile.userAgent
            s.useWideViewPort = true
            s.loadWithOverviewMode = true
        } else {
            s.userAgentString = WebSettings.getDefaultUserAgent(context)
            s.useWideViewPort = false
            s.loadWithOverviewMode = false
        }

        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(s, false)
        }
    }

    private fun installDocumentStartGuard(wv: WebView) {
        if (BuildConfig.DEBUG) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
        val css = adblockEngine?.cosmeticCssFor("https://www.youtube.com/").orEmpty()
        val script = YouTubeAdGuardScript.buildDocumentStartScript(css)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(
                wv,
                script,
                setOf("https://*.youtube.com", "https://youtube.com")
            )
        }
    }

    private fun createWebViewClient() = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url.toString()
            if (!LiteConfig.isAllowedNavigationUrl(url)) {
                return true
            }
            if (LiteConfig.shouldRedirectToYouTubeTv(url, _effectiveMode.value)) {
                view.loadUrl(LiteConfig.YOUTUBE_TV_URL)
                return true
            }
            return false
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            if (url == "about:blank") return
            _currentUrl.value = url
            hasPendingError = false
            if (!firstLoadCompleted) {
                _uiState.value = BrowserUiState.Loading(progressPercent = 30)
            }
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                val css = adblockEngine?.cosmeticCssFor(url).orEmpty()
                view.evaluateJavascript(YouTubeAdGuardScript.buildDocumentStartScript(css), null)
            }
        }

        override fun onPageCommitVisible(view: WebView, url: String) {
            if (url != "about:blank" && !hasPendingError) {
                firstLoadCompleted = true
                _uiState.value = BrowserUiState.Ready
            }
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (url == "about:blank") return
            _currentUrl.value = url
            if (!hasPendingError) {
                firstLoadCompleted = true
                _uiState.value = BrowserUiState.Ready
            }
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError
        ) {
            if (!request.isForMainFrame) return
            hasPendingError = true
            val msg = if (error.errorCode == ERROR_HOST_LOOKUP ||
                error.errorCode == ERROR_CONNECT ||
                error.errorCode == ERROR_TIMEOUT
            ) {
                "No se pudo conectar con YouTube. Verifica tu conexión Wi-Fi o datos."
            } else {
                "Error al cargar YouTube (${error.description})."
            }
            _uiState.value = BrowserUiState.OfflineError(msg, request.url.toString())
        }

        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest
        ): WebResourceResponse? = interceptWithAdblock(request)
    }

    private fun interceptWithAdblock(request: WebResourceRequest): WebResourceResponse? {
        val engine = adblockEngine ?: return null
        val url = request.url.toString()
        if (url.startsWith("data:") || url.startsWith("blob:")) return null

        val sourceUrl = request.requestHeaders["Referer"] ?: _currentUrl.value
        val reqType = inferRequestType(url, request)
        val method = request.method ?: "GET"

        if (!engine.shouldBlock(url, sourceUrl, reqType, method)) {
            return null
        }

        val origin = request.requestHeaders["Origin"]
        val requestedHeaders = request.requestHeaders["Access-Control-Request-Headers"]
            ?: "Content-Type, Authorization, X-Goog-Visitor-Id, X-Goog-AuthUser, X-YouTube-Client-Name, X-YouTube-Client-Version, X-Origin, Range"
        val headers = buildMap {
            put("Access-Control-Allow-Origin", origin ?: "*")
            if (origin != null) {
                put("Access-Control-Allow-Credentials", "true")
            }
            put("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
            put("Access-Control-Allow-Headers", requestedHeaders)
            put("Cache-Control", "no-store")
        }

        if (method.equals("OPTIONS", ignoreCase = true)) {
            return WebResourceResponse(
                "text/plain",
                "utf-8",
                200,
                "OK",
                headers,
                ByteArrayInputStream(ByteArray(0))
            )
        }

        val lower = url.lowercase()
        return when {
            reqType == "script" || lower.endsWith(".js") -> {
                val jsBody = if (lower.contains("ad_status.js")) {
                    "window.google_ad_status = 1;"
                } else {
                    "/* blocked */"
                }
                WebResourceResponse(
                    "application/javascript",
                    "utf-8",
                    200,
                    "OK",
                    headers,
                    ByteArrayInputStream(jsBody.toByteArray(Charsets.UTF_8))
                )
            }
            reqType == "xhr" ||
                lower.contains("/youtubei/") ||
                lower.contains("/get_midroll_info") ||
                lower.contains("/pagead/") ||
                lower.contains("/ptracking") ||
                lower.contains("/api/stats/") -> {
                WebResourceResponse(
                    "application/json",
                    "utf-8",
                    200,
                    "OK",
                    headers,
                    ByteArrayInputStream("{}".toByteArray(Charsets.UTF_8))
                )
            }
            else -> {
                WebResourceResponse(
                    "text/plain",
                    "utf-8",
                    200,
                    "OK",
                    headers,
                    ByteArrayInputStream(ByteArray(0))
                )
            }
        }
    }

    private val transparentPoster: Bitmap by lazy {
        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    }

    private fun createWebChromeClient() = object : WebChromeClient() {
        override fun getDefaultVideoPoster(): Bitmap = transparentPoster

        override fun onProgressChanged(view: WebView?, newProgress: Int) {
            if (!firstLoadCompleted && !hasPendingError && _uiState.value is BrowserUiState.Loading) {
                _uiState.value = BrowserUiState.Loading(progressPercent = newProgress.coerceIn(10, 95))
            }
        }

        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
            if (customViewCallback != null) {
                callback?.onCustomViewHidden()
                return
            }
            customViewCallback = callback
            onCustomFullscreenChanged(view, callback)
        }

        override fun onHideCustomView() {
            customViewCallback = null
            onCustomFullscreenChanged(null, null)
        }
    }

    private fun inferRequestType(url: String, request: WebResourceRequest): String {
        if (request.isForMainFrame) return "document"
        val lower = url.lowercase()
        val dest = request.requestHeaders["Sec-Fetch-Dest"]?.lowercase().orEmpty()
        val mode = request.requestHeaders["Sec-Fetch-Mode"]?.lowercase().orEmpty()
        val accept = request.requestHeaders["Accept"]?.lowercase().orEmpty()
        return when {
            dest == "script" || lower.endsWith(".js") || lower.contains(".js?") || accept.contains("javascript") -> "script"
            dest == "style" || lower.endsWith(".css") || accept.contains("text/css") -> "stylesheet"
            dest == "image" || accept.contains("image/") || lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".webp") -> "image"
            mode == "cors" || dest == "empty" || lower.contains("/youtubei/") || lower.contains("/api/") || lower.contains("/pagead/") || lower.contains("initplayback") -> "xhr"
            else -> "other"
        }
    }
}
