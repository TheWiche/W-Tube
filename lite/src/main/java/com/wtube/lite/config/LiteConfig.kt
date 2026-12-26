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

enum class UiTheme(
    val id: String,
    val displayName: String,
    val bgHex: String,
    val surfaceHex: String,
    val accentHex: String,
    val accentGlowCss: String
) {
    OLED(
        id = "oled",
        displayName = "Negro OLED",
        bgHex = "#000000",
        surfaceHex = "#0B0B10",
        accentHex = "#FF2E4C",
        accentGlowCss = "rgba(255, 46, 76, 0.38)"
    ),
    MIDNIGHT(
        id = "midnight",
        displayName = "Azul Noche",
        bgHex = "#060B16",
        surfaceHex = "#0F172A",
        accentHex = "#38BDF8",
        accentGlowCss = "rgba(56, 189, 248, 0.36)"
    ),
    CLASSIC(
        id = "classic",
        displayName = "Oscuro Suave",
        bgHex = "#0C0C10",
        surfaceHex = "#16161E",
        accentHex = "#E62117",
        accentGlowCss = "rgba(230, 33, 23, 0.35)"
    );

    companion object {
        fun fromId(id: String?): UiTheme =
            entries.firstOrNull { it.id == id } ?: OLED
    }
}

data class UiAppearanceOptions(
    val theme: UiTheme = UiTheme.OLED,
    val hideShorts: Boolean = false,
    val videoOnly: Boolean = true,
    val cleanInterface: Boolean = true,
    val playbackSpeed: Float = 1.0f,
    val backgroundPlayback: Boolean = true
)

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

    var uiTheme: UiTheme
        get() = UiTheme.fromId(prefs.getString(KEY_UI_THEME, null))
        set(value) {
            prefs.edit().putString(KEY_UI_THEME, value.id).apply()
        }

    var hideShorts: Boolean
        get() = prefs.getBoolean(KEY_HIDE_SHORTS, false)
        set(value) {
            prefs.edit().putBoolean(KEY_HIDE_SHORTS, value).apply()
        }

    /** Mobile watch pages show just the player and the videos up next. */
    var videoOnly: Boolean
        get() = prefs.getBoolean(KEY_VIDEO_ONLY, true)
        set(value) {
            prefs.edit().putBoolean(KEY_VIDEO_ONLY, value).apply()
        }

    var cleanInterface: Boolean
        get() = prefs.getBoolean(KEY_CLEAN_INTERFACE, true)
        set(value) {
            prefs.edit().putBoolean(KEY_CLEAN_INTERFACE, value).apply()
        }

    var playbackSpeed: Float
        get() = normalizePlaybackSpeed(prefs.getFloat(KEY_PLAYBACK_SPEED, 1.0f))
        set(value) {
            prefs.edit().putFloat(KEY_PLAYBACK_SPEED, normalizePlaybackSpeed(value)).apply()
        }

    var hasAskedNotificationPermission: Boolean
        get() = prefs.getBoolean(KEY_ASKED_NOTIF_PERM, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ASKED_NOTIF_PERM, value).apply()
        }

    fun isBackgroundPlaybackEnabled(isTelevisionDevice: Boolean): Boolean {
        return if (prefs.contains(KEY_BACKGROUND_PLAYBACK)) {
            prefs.getBoolean(KEY_BACKGROUND_PLAYBACK, !isTelevisionDevice)
        } else {
            !isTelevisionDevice
        }
    }

    fun setBackgroundPlaybackEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BACKGROUND_PLAYBACK, enabled).apply()
    }

    fun toggleBackgroundPlayback(isTelevisionDevice: Boolean): Boolean {
        val next = !isBackgroundPlaybackEnabled(isTelevisionDevice)
        setBackgroundPlaybackEnabled(next)
        return next
    }

    fun currentAppearanceOptions(isTelevisionDevice: Boolean = false): UiAppearanceOptions = UiAppearanceOptions(
        theme = uiTheme,
        hideShorts = hideShorts,
        videoOnly = videoOnly,
        cleanInterface = cleanInterface,
        playbackSpeed = playbackSpeed,
        backgroundPlayback = isBackgroundPlaybackEnabled(isTelevisionDevice)
    )

    fun nextUiTheme(): UiTheme {
        val all = UiTheme.entries
        val next = all[(uiTheme.ordinal + 1) % all.size]
        uiTheme = next
        return next
    }

    fun toggleHideShorts(): Boolean {
        val next = !hideShorts
        hideShorts = next
        return next
    }

    fun toggleVideoOnly(): Boolean {
        val next = !videoOnly
        videoOnly = next
        return next
    }

    fun toggleCleanInterface(): Boolean {
        val next = !cleanInterface
        cleanInterface = next
        return next
    }

    fun nextPlaybackSpeed(): Float {
        val current = playbackSpeed
        val idx = PLAYBACK_SPEEDS.indexOfFirst { kotlin.math.abs(it - current) < 0.01f }
        val next = PLAYBACK_SPEEDS[(idx + 1) % PLAYBACK_SPEEDS.size]
        playbackSpeed = next
        return next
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
        private const val KEY_UI_THEME = "ui_theme"
        private const val KEY_HIDE_SHORTS = "hide_shorts"
        private const val KEY_VIDEO_ONLY = "video_only"
        private const val KEY_CLEAN_INTERFACE = "clean_interface"
        private const val KEY_PLAYBACK_SPEED = "playback_speed"
        private const val KEY_BACKGROUND_PLAYBACK = "background_playback"
        private const val KEY_ASKED_NOTIF_PERM = "asked_notif_perm"

        val PLAYBACK_SPEEDS = listOf(1.0f, 1.25f, 1.5f, 2.0f, 0.75f)

        fun normalizePlaybackSpeed(raw: Float): Float =
            PLAYBACK_SPEEDS.firstOrNull { kotlin.math.abs(it - raw) < 0.01f } ?: 1.0f

        fun formatSpeedLabel(speed: Float): String {
            val normalized = normalizePlaybackSpeed(speed)
            return if (normalized % 1.0f == 0f) {
                "${normalized.toInt()}.0x"
            } else {
                "${normalized}x"
            }
        }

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

        fun isMobileWatchUrl(rawUrl: String?, mode: EffectiveMode): Boolean {
            if (mode != EffectiveMode.MOBILE || rawUrl.isNullOrBlank()) return false
            val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
            val host = uri.host?.lowercase().orEmpty()
            val path = uri.path.orEmpty()
            val isYoutubeHost = host == "m.youtube.com" || host == "www.youtube.com" || host == "youtube.com"
            if (!isYoutubeHost) return false
            return path == "/watch" || path.startsWith("/watch/") || path.startsWith("/shorts/")
        }
    }
}
