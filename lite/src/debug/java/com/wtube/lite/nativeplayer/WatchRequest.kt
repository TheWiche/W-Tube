package com.wtube.lite.nativeplayer

import java.net.URI

/** The video a watch URL points to. Shorts and other pages stay in the web player. */
data class WatchRequest(val videoId: String, val startMs: Long) {
    companion object {
        private val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")
        private val TIME = Regex("(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s?)?")

        fun parse(url: String): WatchRequest? {
            val uri = runCatching { URI(url) }.getOrNull() ?: return null
            val host = uri.host?.lowercase() ?: return null
            if (host != "youtube.com" && !host.endsWith(".youtube.com")) return null
            if (uri.path != "/watch") return null
            val params = uri.rawQuery.orEmpty().split('&')
                .associate { it.substringBefore('=') to it.substringAfter('=', "") }
            val id = params["v"]?.takeIf { VIDEO_ID.matches(it) } ?: return null
            return WatchRequest(id, parseStartMs(params["t"]))
        }

        private fun parseStartMs(value: String?): Long {
            if (value.isNullOrEmpty()) return 0L
            val (h, m, s) = TIME.matchEntire(value)?.destructured ?: return 0L
            val seconds = (h.toLongOrNull() ?: 0L) * 3600 +
                (m.toLongOrNull() ?: 0L) * 60 +
                (s.toLongOrNull() ?: 0L)
            return seconds * 1000
        }
    }
}
