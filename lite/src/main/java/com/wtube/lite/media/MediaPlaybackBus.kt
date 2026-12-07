package com.wtube.lite.media

import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class MediaPlaybackSnapshot(
    val isPlaying: Boolean,
    val title: String,
    val artist: String,
    val artworkUrl: String,
    val durationMs: Long,
    val positionMs: Long,
    val playbackSpeed: Float
)

sealed class MediaCommand {
    data object Play : MediaCommand()
    data object Pause : MediaCommand()
    data object TogglePlayPause : MediaCommand()
    data object Next : MediaCommand()
    data object Previous : MediaCommand()
    data class SeekTo(val positionMs: Long) : MediaCommand()
    data object Stop : MediaCommand()
}

/**
 * Lightweight bridge connecting BackgroundPlaybackService (MediaSession + Notification)
 * with whichever WebView is currently active in LiteMainActivity.
 */
object MediaPlaybackBus {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val _latestSnapshot = MutableStateFlow<MediaPlaybackSnapshot?>(null)
    val latestSnapshot: StateFlow<MediaPlaybackSnapshot?> = _latestSnapshot.asStateFlow()

    @Volatile
    var commandHandler: ((MediaCommand) -> Unit)? = null

    fun updateSnapshot(snapshot: MediaPlaybackSnapshot) {
        _latestSnapshot.value = snapshot
    }

    fun clearSnapshot() {
        _latestSnapshot.value = null
    }

    fun dispatchCommand(command: MediaCommand) {
        mainHandler.post {
            commandHandler?.invoke(command)
        }
    }
}
