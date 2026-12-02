package com.wtube.lite

import android.app.Application
import com.wtube.lite.adblock.FilterListRepository
import com.wtube.lite.config.LiteConfig

/**
 * Application entry point for W-Tube Lite (WebView + adblock-rust).
 */
class WTubeLiteApplication : Application() {
    val liteConfig: LiteConfig by lazy { LiteConfig(this) }
    val filterRepository: FilterListRepository by lazy { FilterListRepository(this) }
}
