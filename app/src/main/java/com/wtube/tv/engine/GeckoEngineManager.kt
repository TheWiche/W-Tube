package com.wtube.tv.engine

import android.content.Context
import com.wtube.tv.BuildConfig
import com.wtube.tv.config.AppConfig
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.StorageController

/**
 * Owns the singleton GeckoRuntime lifecycle, engine-level preferences,
 * built-in WebExtension initialization, and persistent storage management.
 */
class GeckoEngineManager(
    context: Context,
    private val appConfig: AppConfig
) {
    private val appContext = context.applicationContext

    val runtime: GeckoRuntime by lazy { createRuntime() }
    val webExtensionManager: WebExtensionManager by lazy { WebExtensionManager(runtime) }

    /**
     * Ensures GeckoRuntime and uBlock Origin are initialized before loading YouTube TV
     * so ad-blocking is active from the very first request.
     */
    fun initialize(onReady: () -> Unit) {
        webExtensionManager.ensureUBlockOrigin {
            onReady()
        }
    }

    fun clearCaches(): GeckoResult<Void> {
        return runtime.storageController.clearData(StorageController.ClearFlags.ALL_CACHES)
    }

    /**
     * Clears YouTube/Google authentication cookies, DOM storage, and caches while leaving
     * the built-in uBlock Origin extension storage and filter lists intact.
     */
    fun clearSessionAndSignOut(): GeckoResult<Void> {
        val flags = StorageController.ClearFlags.COOKIES or
            StorageController.ClearFlags.DOM_STORAGES or
            StorageController.ClearFlags.AUTH_SESSIONS or
            StorageController.ClearFlags.ALL_CACHES
        return runtime.storageController.clearData(flags)
    }

    fun shutdown() {
        runtime.shutdown()
    }

    private fun createRuntime(): GeckoRuntime {
        val settings = GeckoRuntimeSettings.Builder()
            .javaScriptEnabled(true)
            .webManifest(true)
            .preferredColorScheme(GeckoRuntimeSettings.COLOR_SCHEME_DARK)
            .useMaxScreenDepth(true)
            .automaticFontSizeAdjustment(false)
            .fontSizeFactor(1.0f)
            .fontInflation(false)
            .inputAutoZoomEnabled(false)
            .doubleTapZoomingEnabled(false)
            .forceUserScalableEnabled(false)
            .consoleOutput(BuildConfig.DEBUG)
            .debugLogging(BuildConfig.DEBUG)
            .remoteDebuggingEnabled(BuildConfig.DEBUG)
            .build()

        return GeckoRuntime.create(appContext, settings)
    }
}
