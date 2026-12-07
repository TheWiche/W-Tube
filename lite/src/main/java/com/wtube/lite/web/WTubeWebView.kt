package com.wtube.lite.web

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.webkit.WebView

/**
 * Custom WebView that prevents Chromium/AwContents from suspending HTML5 video/audio
 * pipelines when the Activity moves to background or the screen turns off while
 * background playback is enabled.
 */
class WTubeWebView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.webViewStyle
) : WebView(context, attrs, defStyleAttr) {

    @Volatile
    private var allowBackgroundPlayback: Boolean = false
    private var lastRealWindowVisibility: Int = View.VISIBLE

    fun setBackgroundPlaybackGuard(enabled: Boolean) {
        if (allowBackgroundPlayback == enabled) return
        allowBackgroundPlayback = enabled
        if (!enabled && lastRealWindowVisibility != View.VISIBLE) {
            super.dispatchWindowVisibilityChanged(lastRealWindowVisibility)
            super.onWindowVisibilityChanged(lastRealWindowVisibility)
        } else if (enabled && lastRealWindowVisibility != View.VISIBLE) {
            super.dispatchWindowVisibilityChanged(View.VISIBLE)
            super.onWindowVisibilityChanged(View.VISIBLE)
        }
    }

    override fun dispatchWindowVisibilityChanged(visibility: Int) {
        lastRealWindowVisibility = visibility
        if (allowBackgroundPlayback && visibility != View.VISIBLE) {
            super.dispatchWindowVisibilityChanged(View.VISIBLE)
        } else {
            super.dispatchWindowVisibilityChanged(visibility)
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        lastRealWindowVisibility = visibility
        if (allowBackgroundPlayback && visibility != View.VISIBLE) {
            super.onWindowVisibilityChanged(View.VISIBLE)
        } else {
            super.onWindowVisibilityChanged(visibility)
        }
    }
}
