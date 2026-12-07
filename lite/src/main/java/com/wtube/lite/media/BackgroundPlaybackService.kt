package com.wtube.lite.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.wtube.lite.R
import com.wtube.lite.ui.LiteMainActivity
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground MediaSession service that keeps WebView audio/video alive when
 * the screen turns off or the user switches apps, and exposes lockscreen +
 * notification media controls.
 */
class BackgroundPlaybackService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var notificationManager: NotificationManager
    private lateinit var mediaSession: MediaSession
    private var wakeLock: PowerManager.WakeLock? = null

    private var cachedArtworkUrl: String? = null
    private var cachedArtworkBitmap: Bitmap? = null
    private var artworkFetchJob: Job? = null
    private var noisyReceiverRegistered = false

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                MediaPlaybackBus.dispatchCommand(MediaCommand.Pause)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        createNotificationChannel()
        setupMediaSession()
        registerNoisyReceiver()
        observeSnapshots()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> MediaPlaybackBus.dispatchCommand(MediaCommand.Play)
            ACTION_PAUSE -> MediaPlaybackBus.dispatchCommand(MediaCommand.Pause)
            ACTION_TOGGLE -> MediaPlaybackBus.dispatchCommand(MediaCommand.TogglePlayPause)
            ACTION_NEXT -> MediaPlaybackBus.dispatchCommand(MediaCommand.Next)
            ACTION_PREV -> MediaPlaybackBus.dispatchCommand(MediaCommand.Previous)
            ACTION_STOP -> {
                MediaPlaybackBus.dispatchCommand(MediaCommand.Stop)
                stopServiceCleanly()
                return START_NOT_STICKY
            }
            else -> {
                val snap = MediaPlaybackBus.latestSnapshot.value ?: defaultIdleSnapshot()
                promoteToForeground(snap)
            }
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        MediaPlaybackBus.dispatchCommand(MediaCommand.Stop)
        stopServiceCleanly()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        releaseWakeLock()
        unregisterNoisyReceiver()
        artworkFetchJob?.cancel()
        serviceScope.cancel()
        mediaSession.isActive = false
        mediaSession.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun setupMediaSession() {
        mediaSession = MediaSession(this, "WTubeMediaSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    MediaPlaybackBus.dispatchCommand(MediaCommand.Play)
                }

                override fun onPause() {
                    MediaPlaybackBus.dispatchCommand(MediaCommand.Pause)
                }

                override fun onSkipToNext() {
                    MediaPlaybackBus.dispatchCommand(MediaCommand.Next)
                }

                override fun onSkipToPrevious() {
                    MediaPlaybackBus.dispatchCommand(MediaCommand.Previous)
                }

                override fun onSeekTo(pos: Long) {
                    MediaPlaybackBus.dispatchCommand(MediaCommand.SeekTo(pos))
                }

                override fun onStop() {
                    MediaPlaybackBus.dispatchCommand(MediaCommand.Stop)
                    stopServiceCleanly()
                }
            })
            isActive = true
        }
    }

    private fun observeSnapshots() {
        serviceScope.launch {
            MediaPlaybackBus.latestSnapshot.collect { snapshot ->
                if (snapshot == null) return@collect
                updateWakeLock(snapshot.isPlaying)
                updateMediaSession(snapshot)
                promoteToForeground(snapshot)
                maybeLoadArtwork(snapshot)
            }
        }
    }

    private fun updateMediaSession(snapshot: MediaPlaybackSnapshot) {
        val stateCode = if (snapshot.isPlaying) {
            PlaybackState.STATE_PLAYING
        } else {
            PlaybackState.STATE_PAUSED
        }
        val actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SEEK_TO or
            PlaybackState.ACTION_STOP

        val playbackState = PlaybackState.Builder()
            .setActions(actions)
            .setState(
                stateCode,
                snapshot.positionMs.coerceAtLeast(0L),
                if (snapshot.isPlaying) snapshot.playbackSpeed else 0f,
                SystemClock.elapsedRealtime()
            )
            .build()
        mediaSession.setPlaybackState(playbackState)

        val metadataBuilder = MediaMetadata.Builder()
            .putString(
                MediaMetadata.METADATA_KEY_TITLE,
                snapshot.title.ifBlank { getString(R.string.notif_default_title) }
            )
            .putString(
                MediaMetadata.METADATA_KEY_ARTIST,
                snapshot.artist.ifBlank { getString(R.string.notif_default_artist) }
            )
            .putLong(MediaMetadata.METADATA_KEY_DURATION, snapshot.durationMs.coerceAtLeast(0L))

        val art = if (snapshot.artworkUrl == cachedArtworkUrl) cachedArtworkBitmap else null
        if (art != null) {
            metadataBuilder.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art)
        }
        mediaSession.setMetadata(metadataBuilder.build())
    }

    private fun maybeLoadArtwork(snapshot: MediaPlaybackSnapshot) {
        val url = snapshot.artworkUrl
        if (url.isBlank() || url == cachedArtworkUrl) return
        cachedArtworkUrl = url
        cachedArtworkBitmap = null
        artworkFetchJob?.cancel()
        artworkFetchJob = serviceScope.launch {
            val bmp = withContext(Dispatchers.IO) { fetchScaledBitmap(url) }
            if (bmp != null && cachedArtworkUrl == url) {
                cachedArtworkBitmap = bmp
                val latest = MediaPlaybackBus.latestSnapshot.value ?: snapshot
                updateMediaSession(latest)
                notificationManager.notify(NOTIFICATION_ID, buildNotification(latest))
            }
        }
    }

    private fun promoteToForeground(snapshot: MediaPlaybackSnapshot) {
        val notification = buildNotification(snapshot)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(snapshot: MediaPlaybackSnapshot): Notification {
        val launchIntent = Intent(this, LiteMainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val prevAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_notif_prev),
            getString(R.string.notif_action_prev),
            serviceActionIntent(ACTION_PREV, 1)
        ).build()

        val playPauseAction = if (snapshot.isPlaying) {
            Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_notif_pause),
                getString(R.string.notif_action_pause),
                serviceActionIntent(ACTION_PAUSE, 2)
            ).build()
        } else {
            Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_notif_play),
                getString(R.string.notif_action_play),
                serviceActionIntent(ACTION_PLAY, 2)
            ).build()
        }

        val nextAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_notif_next),
            getString(R.string.notif_action_next),
            serviceActionIntent(ACTION_NEXT, 3)
        ).build()

        val closeAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_close),
            getString(R.string.notif_action_close),
            serviceActionIntent(ACTION_STOP, 4)
        ).build()

        val largeIcon = if (snapshot.artworkUrl == cachedArtworkUrl && cachedArtworkBitmap != null) {
            cachedArtworkBitmap
        } else {
            BitmapFactory.decodeResource(resources, R.drawable.ic_wtube_mark)
        }

        val style = Notification.MediaStyle()
            .setMediaSession(mediaSession.sessionToken)
            .setShowActionsInCompactView(0, 1, 2)

        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_play)
            .setLargeIcon(largeIcon)
            .setContentTitle(snapshot.title.ifBlank { getString(R.string.notif_default_title) })
            .setContentText(snapshot.artist.ifBlank { getString(R.string.notif_default_artist) })
            .setContentIntent(contentPendingIntent)
            .setDeleteIntent(serviceActionIntent(ACTION_STOP, 5))
            .setOngoing(snapshot.isPlaying)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setStyle(style)
            .addAction(prevAction)
            .addAction(playPauseAction)
            .addAction(nextAction)
            .addAction(closeAction)
            .build()
    }

    private fun serviceActionIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, BackgroundPlaybackService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_playback),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_playback_desc)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun updateWakeLock(isPlaying: Boolean) {
        if (isPlaying) {
            acquireWakeLock()
        } else {
            releaseWakeLock()
        }
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(PowerManager::class.java) ?: return
        val current = wakeLock ?: pm.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "WTube::BackgroundMediaWakeLock"
        ).apply {
            setReferenceCounted(false)
            wakeLock = this
        }
        if (!current.isHeld) {
            current.acquire(MAX_WAKELOCK_MS)
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { wl ->
            if (wl.isHeld) {
                runCatching { wl.release() }
            }
        }
    }

    private fun registerNoisyReceiver() {
        if (noisyReceiverRegistered) return
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        ContextCompat.registerReceiver(
            this,
            becomingNoisyReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
        noisyReceiverRegistered = true
    }

    private fun unregisterNoisyReceiver() {
        if (!noisyReceiverRegistered) return
        runCatching { unregisterReceiver(becomingNoisyReceiver) }
        noisyReceiverRegistered = false
    }

    private fun stopServiceCleanly() {
        releaseWakeLock()
        MediaPlaybackBus.clearSnapshot()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun fetchScaledBitmap(rawUrl: String): Bitmap? {
        return runCatching {
            val conn = (URL(rawUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                instanceFollowRedirects = true
            }
            try {
                if (conn.responseCode in 200..299) {
                    conn.inputStream.use { input ->
                        val original = BitmapFactory.decodeStream(input) ?: return@runCatching null
                        val maxDim = 320
                        if (original.width <= maxDim && original.height <= maxDim) {
                            original
                        } else {
                            val ratio = minOf(
                                maxDim.toFloat() / original.width,
                                maxDim.toFloat() / original.height
                            )
                            val scaled = Bitmap.createScaledBitmap(
                                original,
                                (original.width * ratio).toInt().coerceAtLeast(1),
                                (original.height * ratio).toInt().coerceAtLeast(1),
                                true
                            )
                            if (scaled !== original) original.recycle()
                            scaled
                        }
                    }
                } else {
                    null
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun defaultIdleSnapshot() = MediaPlaybackSnapshot(
        isPlaying = false,
        title = getString(R.string.notif_default_title),
        artist = getString(R.string.notif_default_artist),
        artworkUrl = "",
        durationMs = 0L,
        positionMs = 0L,
        playbackSpeed = 1.0f
    )

    companion object {
        private const val CHANNEL_ID = "wtube_playback"
        private const val NOTIFICATION_ID = 2001
        private const val MAX_WAKELOCK_MS = 4L * 60L * 60L * 1000L

        const val ACTION_PLAY = "com.wtube.lite.media.ACTION_PLAY"
        const val ACTION_PAUSE = "com.wtube.lite.media.ACTION_PAUSE"
        const val ACTION_TOGGLE = "com.wtube.lite.media.ACTION_TOGGLE"
        const val ACTION_NEXT = "com.wtube.lite.media.ACTION_NEXT"
        const val ACTION_PREV = "com.wtube.lite.media.ACTION_PREV"
        const val ACTION_STOP = "com.wtube.lite.media.ACTION_STOP"

        fun syncWithState(context: Context, enabled: Boolean, snapshot: MediaPlaybackSnapshot) {
            if (!enabled) {
                stop(context)
                return
            }
            MediaPlaybackBus.updateSnapshot(snapshot)
            val intent = Intent(context, BackgroundPlaybackService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            MediaPlaybackBus.clearSnapshot()
            context.stopService(Intent(context, BackgroundPlaybackService::class.java))
        }
    }
}
