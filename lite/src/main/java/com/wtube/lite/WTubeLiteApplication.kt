package com.wtube.lite

import android.app.Application
import com.wtube.lite.adblock.FilterListRepository
import com.wtube.lite.config.LiteConfig

/**
 * Application entry point for W-Tube (WebView + adblock-rust).
 */
class WTubeLiteApplication : Application() {
    val liteConfig: LiteConfig by lazy { LiteConfig(this) }
    val filterRepository: FilterListRepository by lazy { FilterListRepository(this) }

    override fun onCreate() {
        super.onCreate()
        // Pre-warm native adblock-rust rules in background so startup stays instant and silent.
        filterRepository.prewarmAsync()
    }
}
