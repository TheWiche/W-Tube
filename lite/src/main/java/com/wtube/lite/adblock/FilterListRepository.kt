package com.wtube.lite.adblock

import android.content.Context
import android.util.Log
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed class AdblockStatus {
    data object Loading : AdblockStatus()
    data class Active(val ruleCount: Long, val updatedFromRemote: Boolean) : AdblockStatus()
    data class Error(val message: String) : AdblockStatus()
}

/**
 * Manages bundled baseline filters and automatic background updates from official
 * uAssets / EasyList CDNs so the user never has to maintain filter rules manually.
 */
class FilterListRepository(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cacheFile = File(appContext.filesDir, CACHE_FILE_NAME)
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _status = MutableStateFlow<AdblockStatus>(AdblockStatus.Loading)
    val status: StateFlow<AdblockStatus> = _status.asStateFlow()

    @Volatile
    private var engine: AdblockRustEngine? = null

    fun prewarmAsync() {
        if (engine != null) return
        scope.launch {
            runCatching { ensureInitialized() }
        }
    }

    fun ensureInitialized(): AdblockRustEngine {
        engine?.let { return it }
        synchronized(this) {
            engine?.let { return it }
            val initialRules = loadInitialRulesText()
            val created = AdblockRustEngine(initialRules)
            engine = created
            _status.value = AdblockStatus.Active(
                ruleCount = created.ruleCount(),
                updatedFromRemote = cacheFile.exists()
            )
            refreshRemoteFiltersIfStale(force = false)
            return created
        }
    }

    fun getEngineOrNull(): AdblockRustEngine? = engine

    fun refreshRemoteFiltersIfStale(force: Boolean) {
        val lastUpdateMs = prefs.getLong(KEY_LAST_UPDATE_MS, 0L)
        val isStale = System.currentTimeMillis() - lastUpdateMs >= UPDATE_INTERVAL_MS
        if (!force && !isStale && cacheFile.exists()) return

        scope.launch {
            runCatching {
                val downloaded = StringBuilder()
                for (url in REMOTE_FILTER_URLS) {
                    val body = fetchText(url)
                    if (!body.isNullOrBlank()) {
                        downloaded.appendLine(body)
                    }
                }
                val baseline = loadBundledRulesText()
                if (downloaded.isNotBlank()) {
                    val merged = baseline + "\n" + downloaded.toString()
                    cacheFile.writeText(merged)
                    prefs.edit().putLong(KEY_LAST_UPDATE_MS, System.currentTimeMillis()).apply()
                    val activeEngine = ensureInitialized()
                    activeEngine.reloadRules(merged)
                    val count = activeEngine.ruleCount()
                    Log.i(TAG, "Updated adblock-rust filters from uAssetsCDN: $count rules")
                    _status.value = AdblockStatus.Active(ruleCount = count, updatedFromRemote = true)
                }
            }.onFailure { err ->
                Log.w(TAG, "Background filter update failed (continuing with local rules)", err)
            }
        }
    }

    private fun loadInitialRulesText(): String {
        if (cacheFile.exists() && cacheFile.length() > 0L) {
            val cached = runCatching { cacheFile.readText() }.getOrNull()
            if (!cached.isNullOrBlank()) return cached
        }
        return loadBundledRulesText()
    }

    private fun loadBundledRulesText(): String {
        return runCatching {
            appContext.assets.open(BUNDLED_ASSET_PATH).bufferedReader().use { it.readText() }
        }.getOrDefault(FALLBACK_RULES)
    }

    private fun fetchText(rawUrl: String): String? {
        val conn = (URL(rawUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 12000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "W-Tube/2.0")
        }
        return try {
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val TAG = "FilterListRepository"
        private const val BUNDLED_ASSET_PATH = "filters/default_filters.txt"
        private const val CACHE_FILE_NAME = "wtube_lite_filters_cache.txt"
        private const val PREFS_NAME = "wtube_lite_filters_prefs"
        private const val KEY_LAST_UPDATE_MS = "last_update_ms"
        private const val UPDATE_INTERVAL_MS = 24L * 60L * 60L * 1000L

        private val REMOTE_FILTER_URLS = listOf(
            "https://ublockorigin.github.io/uAssetsCDN/filters/quick-fixes.min.txt",
            "https://ublockorigin.github.io/uAssetsCDN/filters/filters.min.txt"
        )

        private const val FALLBACK_RULES = """
            ||doubleclick.net^
            ||googlesyndication.com^
            ||googleadservices.com^
            ||youtube.com/pagead/
            ||youtube.com/api/stats/ads
            ||youtube.com/ptracking
            ||youtube.com/get_midroll_info
        """
    }
}
