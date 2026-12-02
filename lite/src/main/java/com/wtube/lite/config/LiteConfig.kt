package com.wtube.lite.config

import android.content.Context
import java.net.URI

enum class ExperienceMode(
    val id: String,
    val label: String
) {
    AUTO("auto", "Automático"),
    TV("tv", "Forzar TV"),
    MOBILE("mobile", "Forzar Móvil");

    companion object {
        fun fromId(id: String?): ExperienceMode =
            entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class EffectiveMode {
    TV,
    MOBILE
}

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
    );

    companion object {
        fun fromId(id: String?): UserAgentProfile =
            entries.firstOrNull { it.id == id } ?: TIZEN_SMART_TV
    }
}

class LiteConfig(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var activeUserAgentProfile: UserAgentProfile
        get() = UserAgentProfile.fromId(prefs.getString(KEY_UA_PROFILE, null))
        set(value) {
            prefs.edit().putString(KEY_UA_PROFILE, value.id).apply()
        }

    var experienceMode: ExperienceMode
        get() = ExperienceMode.fromId(prefs.getString(KEY_EXPERIENCE_MODE, null))
        set(value) {
            prefs.edit().putString(KEY_EXPERIENCE_MODE, value.id).apply()
        }

    fun nextUserAgentProfile(): UserAgentProfile {
        val all = UserAgentProfile.entries
        val next = all[(activeUserAgentProfile.ordinal + 1) % all.size]
        activeUserAgentProfile = next
        return next
    }

    fun nextExperienceMode(): ExperienceMode {
        val all = ExperienceMode.entries
        val next = all[(experienceMode.ordinal + 1) % all.size]
        experienceMode = next
        return next
    }

    fun resolveEffectiveMode(isTelevisionDevice: Boolean): EffectiveMode {
        return resolveEffectiveMode(experienceMode, isTelevisionDevice)
    }

    companion object {
        const val YOUTUBE_TV_URL = "https://www.youtube.com/tv"
        const val YOUTUBE_MOBILE_URL = "https://m.youtube.com"
        const val BACK_EXIT_WINDOW_MS = 2000L
        const val LONG_PRESS_MENU_MS = 650L

        private const val PREFS_NAME = "wtube_lite_config"
        private const val KEY_UA_PROFILE = "ua_profile"
        private const val KEY_EXPERIENCE_MODE = "experience_mode"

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

        fun resolveEffectiveMode(
            preference: ExperienceMode,
            isTelevisionDevice: Boolean
        ): EffectiveMode = when (preference) {
            ExperienceMode.AUTO -> if (isTelevisionDevice) EffectiveMode.TV else EffectiveMode.MOBILE
            ExperienceMode.TV -> EffectiveMode.TV
            ExperienceMode.MOBILE -> EffectiveMode.MOBILE
        }

        fun targetUrlFor(mode: EffectiveMode): String = when (mode) {
            EffectiveMode.TV -> YOUTUBE_TV_URL
            EffectiveMode.MOBILE -> YOUTUBE_MOBILE_URL
        }

        fun isAllowedNavigationUrl(rawUrl: String?): Boolean {
            if (rawUrl.isNullOrBlank()) return false
            val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme == "about" || scheme == "blob" || scheme == "data") return true
            if (scheme != "https" && scheme != "http") return false
            val host = uri.host?.lowercase() ?: return false
            return ALLOWED_HOST_SUFFIXES.any { suffix ->
                host == suffix || host.endsWith(".$suffix")
            }
        }

        fun shouldRedirectToYouTubeTv(rawUrl: String?, mode: EffectiveMode): Boolean {
            if (mode == EffectiveMode.MOBILE || rawUrl.isNullOrBlank()) return false
            val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
            val host = uri.host?.lowercase() ?: return false
            val path = uri.path.orEmpty()
            val isMainYoutubeHost = host == "www.youtube.com" ||
                host == "m.youtube.com" ||
                host == "youtube.com"
            if (!isMainYoutubeHost) return false
            if (path == "/tv" || path.startsWith("/tv/")) return false
            if (AUTH_PATH_PREFIXES.any { path.startsWith(it, ignoreCase = true) }) return false
            if (path.startsWith("/api/") || path.startsWith("/s/")) return false
            return true
        }

        fun isHomeScreenUrl(rawUrl: String?, mode: EffectiveMode): Boolean = when (mode) {
            EffectiveMode.TV -> {
                val uri = rawUrl?.let { runCatching { URI(it) }.getOrNull() }
                val host = uri?.host?.lowercase().orEmpty()
                val path = uri?.path.orEmpty()
                val fragment = uri?.rawFragment.orEmpty().lowercase()
                val query = uri?.rawQuery.orEmpty().lowercase()
                (host == "www.youtube.com" || host == "youtube.com") &&
                    (path == "/tv" || path == "/tv/") &&
                    !query.contains("v=") &&
                    (fragment.isEmpty() || fragment == "/" || fragment == "/browse" || fragment == "/browse?c=fewhat_to_watch")
            }
            EffectiveMode.MOBILE -> {
                val uri = rawUrl?.let { runCatching { URI(it) }.getOrNull() }
                val host = uri?.host?.lowercase().orEmpty()
                val path = uri?.path.orEmpty()
                val query = uri?.rawQuery.orEmpty()
                (host == "m.youtube.com" || host == "www.youtube.com" || host == "youtube.com") &&
                    (path.isEmpty() || path == "/") &&
                    query.isEmpty()
            }
        }

        fun isExternalWebFlowUrl(rawUrl: String?, mode: EffectiveMode): Boolean {
            if (mode == EffectiveMode.MOBILE) return true
            val uri = rawUrl?.let { runCatching { URI(it) }.getOrNull() } ?: return true
            val host = uri.host?.lowercase().orEmpty()
            val path = uri.path.orEmpty()
            val isYoutubeTv = (host == "www.youtube.com" || host == "youtube.com") &&
                (path == "/tv" || path.startsWith("/tv/"))
            return !isYoutubeTv
        }
    }
}
