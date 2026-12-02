package com.wtube.tv.engine

import android.content.Context
import android.util.Log
import com.wtube.tv.BuildConfig
import com.wtube.tv.config.AppConfig
import java.io.File
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.StorageController

/**
 * Owns the singleton GeckoRuntime lifecycle, low-RAM TV Box tuning,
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
     * Ensures GeckoRuntime and both ad-blocking extensions are initialized before loading YouTube
     * so ad-blocking and JSON sanitization are active from the very first request.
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
     * the built-in extension storage and filter lists intact.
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
        val configPath = writeGeckoConfigFile()

        val settings = GeckoRuntimeSettings.Builder()
            .configFilePath(configPath)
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
            .fissionEnabled(false)
            .extensionsProcessEnabled(false)
            .lowMemoryDetection(true)
            .isolatedProcessEnabled(false)
            .consoleOutput(BuildConfig.DEBUG)
            .debugLogging(BuildConfig.DEBUG)
            .remoteDebuggingEnabled(BuildConfig.DEBUG)
            .build()

        return GeckoRuntime.create(appContext, settings)
    }

    /**
     * Writes low-RAM / hardware-codec preferences for GeckoView:
     * - Disables AV1 software decoding (prevents CPU spikes on older ARMv7 TV Boxes)
     * - Forces hardware MediaCodec video decoding (H.264 / VP9)
     * - Keeps single content process & bounds memory/media caches
     */
    private fun writeGeckoConfigFile(): String {
        val configFile = File(appContext.filesDir, GECKO_CONFIG_FILE_NAME)
        val yaml = """
            prefs:
              media.av1.enabled: false
              media.hardware-video-decoding.enabled: true
              media.hardware-video-decoding.force-enabled: false
              dom.ipc.processCount: 1
              fission.autostart: false
              extensions.webextensions.remote: false
              browser.cache.memory.capacity: 32768
              browser.cache.disk.capacity: 131072
              media.cache_size: 65536
        """.trimIndent() + "\n"

        runCatching {
            configFile.writeText(yaml)
        }.onFailure { err ->
            Log.w(TAG, "Failed to write Gecko config YAML", err)
        }
        return configFile.absolutePath
    }

    companion object {
        private const val TAG = "GeckoEngineManager"
        private const val GECKO_CONFIG_FILE_NAME = "wtube-geckoview-config.yaml"
    }
}
