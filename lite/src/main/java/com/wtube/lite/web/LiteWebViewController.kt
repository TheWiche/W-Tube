package com.wtube.lite.web

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ScriptHandler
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
import com.wtube.lite.media.MediaCommand
import com.wtube.lite.media.MediaPlaybackSnapshot
import com.wtube.lite.ui.BrowserUiState
import java.io.ByteArrayInputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Controls Android System WebView paired with native adblock-rust filtering,
 * document_start YouTube player JSON ad-stripping, and custom UI theming.
 */
class LiteWebViewController(
    private val context: Context,
    private val liteConfig: LiteConfig,
    private val filterRepository: FilterListRepository,
    initialMode: EffectiveMode,
    private val isTelevisionDevice: () -> Boolean = { false },
    private val onCustomFullscreenChanged: (View?, WebChromeClient.CustomViewCallback?) -> Unit,
    private val onWatchNavigationStarted: (String) -> Unit = {},
    private val onBrowsePageVisited: (String) -> Unit = {},
    private val onMediaStateChanged: (MediaPlaybackSnapshot) -> Unit = {}
) {
    private val _uiState = MutableStateFlow<BrowserUiState>(BrowserUiState.Loading)
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    private val _effectiveMode = MutableStateFlow(initialMode)
    val effectiveMode: StateFlow<EffectiveMode> = _effectiveMode.asStateFlow()

    private val _currentUrl = MutableStateFlow(LiteConfig.targetUrlFor(initialMode))
    val currentUrl: StateFlow<String> = _currentUrl.asStateFlow()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val readyFallbackRunnable = Runnable {
        if (!hasPendingError) {
            markAppReady()
        }
    }

    private var webView: WebView? = null
    private var adblockEngine: AdblockRustEngine? = null
    private var documentStartHandler: ScriptHandler? = null
    private var hasPendingError = false
    private var firstLoadCompleted = false
    private var serviceWorkerInstalled = false
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private inner class WTubeJsBridge {
        @JavascriptInterface
        fun notifyAppPainted() {
            mainHandler.post {
                if (!hasPendingError) {
                    markAppReady()
                }
            }
        }

        @JavascriptInterface
        fun onMediaState(
            isPlaying: Boolean,
            title: String?,
            artist: String?,
            artworkUrl: String?,
            durationMs: Long,
            positionMs: Long,
            playbackSpeed: Float
        ) {
            val snapshot = MediaPlaybackSnapshot(
                isPlaying = isPlaying,
                title = title.orEmpty(),
                artist = artist.orEmpty(),
                artworkUrl = artworkUrl.orEmpty(),
                durationMs = durationMs.coerceAtLeast(0L),
                positionMs = positionMs.coerceAtLeast(0L),
                playbackSpeed = if (playbackSpeed > 0f) playbackSpeed else 1.0f
            )
            mainHandler.post { onMediaStateChanged(snapshot) }
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    fun attach(targetWebView: WebView) {
        webView = targetWebView
        adblockEngine = filterRepository.ensureInitialized()

        configureWebViewInstance(targetWebView)
        if (!serviceWorkerInstalled) {
            installServiceWorkerFilter()
            serviceWorkerInstalled = true
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private fun configureWebViewInstance(targetWebView: WebView) {
        val bgColor = Color.parseColor(liteConfig.uiTheme.bgHex)
        targetWebView.setBackgroundColor(bgColor)
        targetWebView.isFocusable = true
        targetWebView.isFocusableInTouchMode = true

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(targetWebView, true)

        applyWebSettings(targetWebView, _effectiveMode.value)
        targetWebView.removeJavascriptInterface("__wtubeBridge")
        targetWebView.addJavascriptInterface(WTubeJsBridge(), "__wtubeBridge")
        installDocumentStartGuard(targetWebView)

        targetWebView.webViewClient = createWebViewClient()
        targetWebView.webChromeClient = createWebChromeClient()
    }

    fun swapPrimaryToBrowseWebView(newBrowseWebView: WebView, browseUrl: String) {
        mainHandler.removeCallbacks(readyFallbackRunnable)
        documentStartHandler = null
        webView = newBrowseWebView
        hasPendingError = false
        firstLoadCompleted = true
        _uiState.value = BrowserUiState.Ready
        _currentUrl.value = browseUrl
        configureWebViewInstance(newBrowseWebView)
        newBrowseWebView.loadUrl(browseUrl)
    }

    fun adoptExistingAsPrimary(existingWebView: WebView) {
        mainHandler.removeCallbacks(readyFallbackRunnable)
        webView = existingWebView
        hasPendingError = false
        firstLoadCompleted = true
        _uiState.value = BrowserUiState.Ready
        _currentUrl.value = existingWebView.url ?: _currentUrl.value
        existingWebView.evaluateJavascript(
            "if (window.__wtubeSetMiniMode) { window.__wtubeSetMiniMode(false); }",
            null
        )
        applyUiAppearanceLive()
    }

    fun detachClientCallbacks(target: WebView) {
        target.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? = interceptWithAdblock(request)
        }
        target.webChromeClient = object : WebChromeClient() {
            override fun getDefaultVideoPoster(): Bitmap = transparentPoster
        }
    }

    fun currentWebView(): WebView? = webView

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
        mainHandler.removeCallbacks(readyFallbackRunnable)
        hasPendingError = false
        _uiState.value = BrowserUiState.Loading
        webView?.loadUrl(target)
    }

    fun reload(bypassCache: Boolean = false) {
        val wv = webView ?: return
        mainHandler.removeCallbacks(readyFallbackRunnable)
        hasPendingError = false
        firstLoadCompleted = false
        _uiState.value = BrowserUiState.Loading
        if (bypassCache) {
            wv.clearCache(true)
        }
        if (wv.url.isNullOrBlank()) {
            wv.loadUrl(LiteConfig.targetUrlFor(_effectiveMode.value))
        } else {
            wv.reload()
        }
    }

    fun applyUiAppearanceLive() {
        val wv = webView ?: return
        val options = liteConfig.currentAppearanceOptions(isTelevisionDevice())
        wv.setBackgroundColor(Color.parseColor(options.theme.bgHex))
        installDocumentStartGuard(wv)
        val cfgJson = YouTubeAdGuardScript.buildUiConfigJson(options)
        wv.evaluateJavascript(
            "if (window.__wtubeApplyUiConfig) { window.__wtubeApplyUiConfig($cfgJson); }",
            null
        )
    }

    fun dispatchMediaCommand(target: WebView?, command: MediaCommand) {
        val wv = target ?: webView ?: return
        val js = when (command) {
            MediaCommand.Play -> "window.__wtubeMediaAction && window.__wtubeMediaAction('play');"
            MediaCommand.Pause -> "window.__wtubeMediaAction && window.__wtubeMediaAction('pause');"
            MediaCommand.TogglePlayPause -> "window.__wtubeMediaAction && window.__wtubeMediaAction('toggle');"
            MediaCommand.Next -> "window.__wtubeMediaAction && window.__wtubeMediaAction('next');"
            MediaCommand.Previous -> "window.__wtubeMediaAction && window.__wtubeMediaAction('prev');"
            is MediaCommand.SeekTo -> "window.__wtubeMediaAction && window.__wtubeMediaAction('seek', ${command.positionMs});"
            MediaCommand.Stop -> "window.__wtubeMediaAction && window.__wtubeMediaAction('stop');"
        }
        wv.evaluateJavascript(js, null)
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
                firstLoadCompleted = false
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
        webView?.evaluateJavascript(
            "if (window.__wtubeOnBackground) { window.__wtubeOnBackground(false); }",
            null
        )
    }

    fun onPause(allowBackgroundPlayback: Boolean = false) {
        CookieManager.getInstance().flush()
        if (allowBackgroundPlayback) {
            webView?.evaluateJavascript(
                "if (window.__wtubeOnBackground) { window.__wtubeOnBackground(true); }",
                null
            )
        } else {
            webView?.onPause()
        }
    }

    fun destroy() {
        mainHandler.removeCallbacksAndMessages(null)
        documentStartHandler?.remove()
        documentStartHandler = null
        customViewCallback = null
        webView?.apply {
            removeJavascriptInterface("__wtubeBridge")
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

    fun isMobileWatchPage(): Boolean =
        LiteConfig.isMobileWatchUrl(webView?.url ?: _currentUrl.value, _effectiveMode.value)

    fun showOfflineError(reason: String, failingUrl: String? = _currentUrl.value) {
        mainHandler.removeCallbacks(readyFallbackRunnable)
        hasPendingError = true
        _uiState.value = BrowserUiState.OfflineError(reason = reason, failingUrl = failingUrl)
    }

    private fun markAppReady() {
        mainHandler.removeCallbacks(readyFallbackRunnable)
        firstLoadCompleted = true
        if (_uiState.value !is BrowserUiState.Ready) {
            _uiState.value = BrowserUiState.Ready
        }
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
        val script = YouTubeAdGuardScript.buildDocumentStartScript(
            cosmeticCss = css,
            uiOptions = liteConfig.currentAppearanceOptions(isTelevisionDevice())
        )
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            documentStartHandler?.remove()
            documentStartHandler = WebViewCompat.addDocumentStartJavaScript(
                wv,
                script,
                setOf("https://*.youtube.com", "https://youtube.com")
            )
        }
    }

    private fun handleUrlVisit(url: String) {
        if (url == "about:blank") return
        _currentUrl.value = url
        if (_effectiveMode.value == EffectiveMode.MOBILE) {
            if (LiteConfig.isMobileWatchUrl(url, EffectiveMode.MOBILE)) {
                onWatchNavigationStarted(url)
            } else if (LiteConfig.isAllowedNavigationUrl(url) &&
                !url.contains("accounts.google.com")
            ) {
                onBrowsePageVisited(url)
            }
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

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            super.doUpdateVisitedHistory(view, url, isReload)
            handleUrlVisit(url)
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            if (url == "about:blank") return
            handleUrlVisit(url)
            hasPendingError = false
            if (!firstLoadCompleted) {
                _uiState.value = BrowserUiState.Loading
            }
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                val css = adblockEngine?.cosmeticCssFor(url).orEmpty()
                view.evaluateJavascript(
                    YouTubeAdGuardScript.buildDocumentStartScript(
                        cosmeticCss = css,
                        uiOptions = liteConfig.currentAppearanceOptions(isTelevisionDevice())
                    ),
                    null
                )
            }
        }

        override fun onPageCommitVisible(view: WebView, url: String) {
            if (url != "about:blank" && !hasPendingError && !firstLoadCompleted) {
                mainHandler.removeCallbacks(readyFallbackRunnable)
                mainHandler.postDelayed(readyFallbackRunnable, READY_FALLBACK_DELAY_MS)
            }
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (url == "about:blank") return
            handleUrlVisit(url)
            if (!hasPendingError) {
                if (LiteConfig.isExternalWebFlowUrl(url, _effectiveMode.value) &&
                    _effectiveMode.value == EffectiveMode.TV
                ) {
                    markAppReady()
                } else if (!firstLoadCompleted) {
                    mainHandler.removeCallbacks(readyFallbackRunnable)
                    mainHandler.postDelayed(readyFallbackRunnable, 350L)
                }
            }
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError
        ) {
            if (!request.isForMainFrame) return
            mainHandler.removeCallbacks(readyFallbackRunnable)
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

    private fun isProtectedPlaybackRequest(url: String): Boolean {
        val lower = url.lowercase()
        if (lower.contains("jnn-pa.googleapis.com")) return true
        if ((lower.contains("youtube.com/s/_/") || lower.contains("youtube.com/static/")) &&
            !lower.contains("ad")
        ) {
            return true
        }
        if (lower.contains("/youtubei/v1/player") && !lower.contains("/ad_break")) return true
        if (lower.contains("/youtubei/v1/get_watch") ||
            lower.contains("/youtubei/v1/next") ||
            lower.contains("/youtubei/v1/browse") ||
            lower.contains("/youtubei/v1/search") ||
            lower.contains("/youtubei/v1/guide")
        ) {
            return true
        }
        if (lower.contains(".googlevideo.com/") &&
            (lower.contains("/videoplayback") || lower.contains("/initplayback"))
        ) {
            val isExplicitAdStream = lower.contains("&oad=") ||
                lower.contains("&ctier=l") ||
                lower.contains("dclk_video_ads")
            return !isExplicitAdStream
        }
        return false
    }

    private fun interceptWithAdblock(request: WebResourceRequest): WebResourceResponse? {
        val engine = adblockEngine ?: return null
        val url = request.url.toString()
        if (url.startsWith("data:") || url.startsWith("blob:")) return null
        if (isProtectedPlaybackRequest(url)) return null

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

        override fun onPermissionRequest(request: PermissionRequest?) {
            if (request == null) return
            val originHost = request.origin?.host?.lowercase().orEmpty()
            val trusted = originHost == "youtube.com" ||
                originHost.endsWith(".youtube.com") ||
                originHost.endsWith(".youtube-nocookie.com")
            if (trusted && request.resources.contains(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID)) {
                request.grant(arrayOf(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID))
            } else {
                request.deny()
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

    companion object {
        private const val READY_FALLBACK_DELAY_MS = 1800L
    }
}
