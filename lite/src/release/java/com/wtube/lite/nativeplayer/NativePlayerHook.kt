package com.wtube.lite.nativeplayer

import android.app.Activity
import android.webkit.WebView

/** The native player is still a prototype and only ships in debug builds (see src/debug). */
object NativePlayerHook {
    @Suppress("UNUSED_PARAMETER")
    fun onWatchUrl(activity: Activity, webView: WebView?, url: String) = Unit

    fun onBrowsePage() = Unit
}
