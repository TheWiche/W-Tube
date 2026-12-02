package com.wtube.tv

import android.app.Application
import com.wtube.tv.config.AppConfig
import com.wtube.tv.engine.GeckoEngineManager

/**
 * Application entry point holding long-lived engine and configuration singletons
 * so GeckoRuntime and extension state persist smoothly across activity restarts.
 */
class WTubeApplication : Application() {
    val appConfig: AppConfig by lazy { AppConfig(this) }
    val geckoEngineManager: GeckoEngineManager by lazy {
        GeckoEngineManager(this, appConfig)
    }
}
