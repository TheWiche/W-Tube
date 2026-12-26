package com.wtube.lite.nativeplayer

import android.app.Activity
import android.content.Intent
import android.webkit.WebView
import com.wtube.lite.config.LiteConfig
import java.lang.ref.WeakReference

/**
 * Debug-only prototype: opens mobile watch pages in [NativePlayerActivity] instead of the web
 * player. The web page stays on the feed underneath, and is used again if the native path fails.
 */
object NativePlayerHook {
    private var webViewRef = WeakReference<WebView>(null)
    private var openVideoId: String? = null

    /** A video the user (or a failure) sent back to the web player. */
    private var webOnlyVideoId: String? = null
    private var webOnlyPageShown = false

    fun onWatchUrl(activity: Activity, webView: WebView?, url: String) {
        val request = WatchRequest.parse(url) ?: return
        if (webView == null) return
        if (request.videoId == webOnlyVideoId) {
            webOnlyPageShown = true
            return
        }
        if (openVideoId != null) return

        webOnlyVideoId = null
        openVideoId = request.videoId
        webViewRef = WeakReference(webView)

        webView.evaluateJavascript(PAUSE_WEB_VIDEO, null)
        // Posted: navigating from inside the WebViewClient callback is not reliable.
        webView.post {
            if (webView.canGoBack()) webView.goBack() else webView.loadUrl(LiteConfig.YOUTUBE_MOBILE_URL)
        }
        activity.startActivity(
            Intent(activity, NativePlayerActivity::class.java)
                .putExtra(NativePlayerActivity.EXTRA_VIDEO_ID, request.videoId)
                .putExtra(NativePlayerActivity.EXTRA_START_MS, request.startMs)
        )
    }

    fun onBrowsePage() {
        // Once the user leaves the web watch page, the next tap goes native again.
        // Ignore late callbacks from the feed that arrive before the fallback page has loaded.
        if (!webOnlyPageShown) return
        val current = webViewRef.get()?.url ?: return
        if (WatchRequest.parse(current) == null) webOnlyVideoId = null
    }

    fun playInWeb(videoId: String) {
        webOnlyVideoId = videoId
        webOnlyPageShown = false
        val webView = webViewRef.get() ?: return
        webView.post { webView.loadUrl("${LiteConfig.YOUTUBE_MOBILE_URL.trimEnd('/')}/watch?v=$videoId") }
    }

    fun onPlayerClosed() {
        openVideoId = null
    }

    private const val PAUSE_WEB_VIDEO =
        "document.querySelectorAll('video').forEach(function(v){v.pause();});"
}
