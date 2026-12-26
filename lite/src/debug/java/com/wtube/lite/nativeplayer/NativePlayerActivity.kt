package com.wtube.lite.nativeplayer

import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo

/** Debug-only prototype of a player that fetches just the video, without the YouTube page. */
@OptIn(UnstableApi::class)
class NativePlayerActivity : AppCompatActivity() {

    private lateinit var videoId: String
    private lateinit var playerView: PlayerView
    private lateinit var infoText: TextView
    private lateinit var topBar: LinearLayout
    private var player: ExoPlayer? = null
    private var title: String = ""
    private var openedAtMs = 0L
    private var firstFrameMs: Long? = null
    private var videoHeight = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openedAtMs = SystemClock.elapsedRealtime()
        videoId = intent.getStringExtra(EXTRA_VIDEO_ID) ?: return finish()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buildLayout()
        hideSystemBars()

        val startMs = savedInstanceState?.getLong(EXTRA_START_MS)
            ?: intent.getLongExtra(EXTRA_START_MS, 0L)
        lifecycleScope.launch { load(startMs) }
    }

    private suspend fun load(startMs: Long) {
        try {
            // Awaited from outside the IO call so the timeout fires even while a socket blocks.
            val extraction = lifecycleScope.async(Dispatchers.IO) {
                runCatching {
                    NewPipe.init(ExtractorDownloader)
                    StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$videoId")
                }
            }
            val info = withTimeout(EXTRACTION_TIMEOUT_MS) { extraction.await() }.getOrThrow()
            val hlsUrl = info.hlsUrl
            if (hlsUrl.isNullOrEmpty()) return fallBackToWeb("sin lista HLS")
            title = info.name
            refreshInfo()
            play(hlsUrl, startMs)
        } catch (e: TimeoutCancellationException) {
            fallBackToWeb("tardó demasiado")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Extraction failed for $videoId", e)
            fallBackToWeb(e.javaClass.simpleName)
        } catch (e: LinkageError) {
            // A library incompatible with this Android version must not take the app down.
            Log.e(TAG, "Extractor cannot run on this device", e)
            fallBackToWeb(e.javaClass.simpleName)
        }
    }

    private fun play(hlsUrl: String, startMs: Long) {
        val exo = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        player = exo
        playerView.player = exo
        exo.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                if (firstFrameMs == null) firstFrameMs = SystemClock.elapsedRealtime() - openedAtMs
                refreshInfo()
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                videoHeight = videoSize.height
                refreshInfo()
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.w(TAG, "Playback failed for $videoId", error)
                fallBackToWeb(error.errorCodeName)
            }
        })
        val item = MediaItem.Builder()
            .setUri(hlsUrl)
            .setMimeType(MimeTypes.APPLICATION_M3U8)
            .build()
        if (startMs > 0) exo.setMediaItem(item, startMs) else exo.setMediaItem(item)
        exo.playWhenReady = true
        exo.prepare()
    }

    private fun refreshInfo() {
        val timing = firstFrameMs?.let {
            String.format(Locale.getDefault(), "arrancó en %.1f s", it / 1000.0)
        } ?: "cargando…"
        val quality = if (videoHeight > 0) " · ${videoHeight}p" else ""
        infoText.text = "$title\nNativo · $timing$quality"
    }

    private fun showQualityDialog() {
        val exo = player ?: return
        val formats = exo.currentTracks.groups
            .filter { it.type == C.TRACK_TYPE_VIDEO }
            .flatMap { group ->
                (0 until group.length)
                    .filter { group.isTrackSupported(it) }
                    .map { group.getTrackFormat(it) }
            }
            .sortedByDescending { it.height }
            .distinctBy { qualityLabel(it) }
        if (formats.isEmpty()) return
        val labels = (listOf("Automática") + formats.map(::qualityLabel)).toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Calidad")
            .setItems(labels) { _, index -> selectQuality(formats.getOrNull(index - 1)) }
            .show()
    }

    private fun qualityLabel(format: Format): String {
        val fps = if (format.frameRate > 30f) format.frameRate.toInt().toString() else ""
        return "${minOf(format.width, format.height)}p$fps"
    }

    private fun selectQuality(format: Format?) {
        val exo = player ?: return
        val params = exo.trackSelectionParameters.buildUpon()
        if (format == null) {
            params.clearVideoSizeConstraints().setMinVideoSize(0, 0)
        } else {
            params.setMaxVideoSize(format.width, format.height)
                .setMinVideoSize(format.width, format.height)
        }
        exo.trackSelectionParameters = params.build()
    }

    private fun fallBackToWeb(reason: String?) {
        if (isFinishing || isDestroyed) return
        if (reason != null) {
            Toast.makeText(this, "Se abre en la web ($reason)", Toast.LENGTH_LONG).show()
        }
        NativePlayerHook.playInWeb(videoId)
        finish()
    }

    private fun buildLayout() {
        val dp = resources.displayMetrics.density
        fun px(value: Int) = (value * dp).toInt()

        playerView = PlayerView(this).apply {
            setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
            setShowNextButton(false)
            setShowPreviousButton(false)
        }
        infoText = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 13f
            maxLines = 2
            setShadowLayer(4f, 0f, 0f, 0xFF000000.toInt())
        }
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(12), px(8), px(12), px(8))
            addView(infoText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(Button(context).apply {
                text = "Calidad"
                setOnClickListener { showQualityDialog() }
            })
            addView(Button(context).apply {
                text = "Ver en web"
                setOnClickListener { fallBackToWeb(null) }
            })
        }
        playerView.setControllerVisibilityListener(
            PlayerView.ControllerVisibilityListener { visibility -> topBar.visibility = visibility }
        )

        val root = FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            addView(playerView, FrameLayout.LayoutParams(-1, -1))
            addView(topBar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        }
        ViewCompat.setOnApplyWindowInsetsListener(topBar) { view, insets ->
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            view.setPadding(px(12) + cutout.left, px(8) + cutout.top, px(12) + cutout.right, px(8))
            insets
        }
        topBar.visibility = View.VISIBLE
        setContentView(root)
        refreshInfo()
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        player?.let { outState.putLong(EXTRA_START_MS, it.currentPosition) }
    }

    override fun onStop() {
        player?.pause()
        super.onStop()
    }

    override fun onDestroy() {
        player?.release()
        player = null
        if (isFinishing) NativePlayerHook.onPlayerClosed()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_VIDEO_ID = "videoId"
        const val EXTRA_START_MS = "startMs"
        private const val EXTRACTION_TIMEOUT_MS = 15_000L
        private const val TAG = "WTubeNativePlayer"
    }
}
