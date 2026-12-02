package com.wtube.tv.config

import android.content.Context
import java.net.URI

/**
 * Supported Smart TV User-Agent profiles to force YouTube's official TV Leanback interface.
 */
enum class UserAgentProfile(
    val id: String,
    val displayName: String,
    val userAgent: String
) {
    TIZEN_SMART_TV(
        id = "tizen_smart_tv",
        displayName = "Samsung Tizen Smart TV",
        userAgent = "Mozilla/5.0 (SMART-TV; Linux; Tizen 9.0) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) SamsungBrowser/8.0 Chrome/120.0.6099.0 TV Safari/537.36"
    ),
    COBALT_ANDROID_TV(
        id = "cobalt_android_tv",
        displayName = "Cobalt Android TV",
        userAgent = "Mozilla/5.0 (Linux arm64-v8a; Android 10) " +
            "Cobalt/26.android.1.1036487-gold (unlike Gecko) v8/11.4.183.40-jit gles Starboard/17"
    ),
    PS4_LEANBACK(
        id = "ps4_leanback",
        displayName = "PS4 Leanback (Gecko)",
        userAgent = "Mozilla/5.0 (PS4; Leanback Shell) Gecko/20100101 " +
            "Firefox/128.0 LeanbackShell/01.00.01.75 Sony PS4/"
    );

    companion object {
        fun fromId(id: String?): UserAgentProfile =
            entries.firstOrNull { it.id == id } ?: TIZEN_SMART_TV
    }
}

/**
 * Centralized application configuration, URL policies, and persisted user preferences.
 */
class AppConfig(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var activeUserAgentProfile: UserAgentProfile
        get() = UserAgentProfile.fromId(prefs.getString(KEY_UA_PROFILE, null))
        set(value) {
            prefs.edit().putString(KEY_UA_PROFILE, value.id).apply()
        }

    fun nextUserAgentProfile(): UserAgentProfile {
        val all = UserAgentProfile.entries
        val next = all[(activeUserAgentProfile.ordinal + 1) % all.size]
        activeUserAgentProfile = next
        return next
    }

    companion object {
        const val YOUTUBE_TV_URL = "https://www.youtube.com/tv"

        const val UBLOCK_EXTENSION_ID = "uBlock0@raymondhill.net"
        const val UBLOCK_BUILTIN_URI = "resource://android/assets/ublock_origin/"

        const val BACK_EXIT_WINDOW_MS = 2000L
        const val LONG_PRESS_MENU_MS = 650L

        private const val PREFS_NAME = "wtube_tv_config"
        private const val KEY_UA_PROFILE = "ua_profile"

        private val ALLOWED_HOST_SUFFIXES = listOf(
            "youtube.com",
            "youtu.be",
            "googlevideo.com",
            "ytimg.com",
            "google.com",
            "gstatic.com",
            "googleusercontent.com",
            "youtube-nocookie.com"
        )

        private val AUTH_PATH_PREFIXES = listOf(
            "/activate",
            "/signin",
            "/tv/signin",
            "/o/oauth2",
            "/ServiceLogin",
            "/v3/signin",
            "/Logout"
        )

        /**
         * Returns true if the URL belongs to YouTube / Google authentication infrastructure
         * and should be permitted inside the dedicated YouTube TV browser.
         */
        fun isAllowedNavigationUrl(rawUrl: String?): Boolean {
            if (rawUrl.isNullOrBlank()) return false
            val uri = parseUri(rawUrl) ?: return false
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme == "about" || scheme == "blob" || scheme == "data") return true
            if (scheme != "https" && scheme != "http") return false
            val host = uri.host?.lowercase() ?: return false
            return ALLOWED_HOST_SUFFIXES.any { suffix ->
                host == suffix || host.endsWith(".$suffix")
            }
        }

        /**
         * Detects redirects to desktop/mobile YouTube so we can steer back to /tv
         * unless the user is in an authentication or TV-code activation flow.
         */
        fun shouldRedirectToYouTubeTv(rawUrl: String?): Boolean {
            if (rawUrl.isNullOrBlank()) return false
            val uri = parseUri(rawUrl) ?: return false
            val host = uri.host?.lowercase() ?: return false
            val path = uri.path.orEmpty()
            val isMainYoutubeHost = host == "www.youtube.com" ||
                host == "m.youtube.com" ||
                host == "youtube.com"
            if (!isMainYoutubeHost) return false
            if (path == "/tv" || path.startsWith("/tv/")) return false
            if (AUTH_PATH_PREFIXES.any { path.startsWith(it, ignoreCase = true) }) return false
            // Allow embed / api / static endpoints if ever navigated directly
            if (path.startsWith("/api/") || path.startsWith("/s/")) return false
            return true
        }

        /**
         * Returns true when the current URL represents the YouTube TV home/browse feed
         * (as opposed to active playback, search, settings, or Google sign-in).
         */
        fun isYouTubeTvHomeUrl(rawUrl: String?): Boolean {
            if (rawUrl.isNullOrBlank()) return false
            val uri = parseUri(rawUrl) ?: return false
            val host = uri.host?.lowercase() ?: return false
            if (host != "www.youtube.com" && host != "youtube.com") return false
            val path = uri.path.orEmpty()
            if (path != "/tv" && path != "/tv/") return false

            val fragment = uri.rawFragment.orEmpty().lowercase()
            val query = uri.rawQuery.orEmpty().lowercase()
            if (query.contains("v=")) return false
            return fragment.isEmpty() ||
                fragment == "/" ||
                fragment == "/browse" ||
                fragment == "/browse?c=fewhat_to_watch"
        }

        /**
         * Returns true when the URL is outside the YouTube TV SPA (e.g., Google account login),
         * where standard browser history back is appropriate.
         */
        fun isExternalWebFlowUrl(rawUrl: String?): Boolean {
            if (rawUrl.isNullOrBlank()) return false
            val uri = parseUri(rawUrl) ?: return false
            val host = uri.host?.lowercase() ?: return false
            val path = uri.path.orEmpty()
            val isYoutubeTv = (host == "www.youtube.com" || host == "youtube.com") &&
                (path == "/tv" || path.startsWith("/tv/"))
            return !isYoutubeTv
        }

        private fun parseUri(rawUrl: String): URI? {
            return runCatching { URI(rawUrl) }.getOrNull()
        }
    }
}
