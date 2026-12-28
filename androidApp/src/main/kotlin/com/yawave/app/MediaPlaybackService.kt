package com.yawave.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import com.yawave.app.audio.MediaPlaybackBridge
import com.yawave.app.audio.MediaPlaybackSnapshot
import com.yawave.app.audio.needsMediaMetadataUpdate
import com.yawave.app.audio.needsMediaNotificationUpdate
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Foreground service that keeps audio playback, MediaSession controls, album artwork,
 * and track transitions alive when the screen turns off, the app is backgrounded,
 * or swiped from Recents.
 */
class MediaPlaybackService : Service() {

    private var mediaSession: MediaSession? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastWakeLockPlaying: Boolean = false
    private var lastWakeLockTrackId: String? = null
    private var isInForeground: Boolean = false
    private var lastMetadataSnapshot: MediaPlaybackSnapshot? = null
    private var lastMetadataArtwork: Bitmap? = null
    private var lastNotificationSnapshot: MediaPlaybackSnapshot? = null
    private var lastNotificationArtwork: Bitmap? = null

    private val coverExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var requestedCoverUrl: String? = null

    @Volatile
    private var cachedCoverUrl: String? = null

    @Volatile
    private var cachedCoverBitmap: Bitmap? = null

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        ensureNotificationChannel()

        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "YaWave:MediaPlayback")?.apply {
            setReferenceCounted(false)
        }

        mediaSession = MediaSession(this, "YaWavePlayback").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    MediaPlaybackBridge.controlHandler?.onPlay()
                }

                override fun onPause() {
                    MediaPlaybackBridge.controlHandler?.onPause()
                }

                override fun onSkipToNext() {
                    MediaPlaybackBridge.controlHandler?.onNext()
                }

                override fun onSkipToPrevious() {
                    MediaPlaybackBridge.controlHandler?.onPrev()
                }

                override fun onSeekTo(pos: Long) {
                    MediaPlaybackBridge.controlHandler?.onSeekTo(pos)
                }

                override fun onStop() {
                    MediaPlaybackBridge.controlHandler?.onPause()
                    stopForegroundAndSelf()
                }
            })
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val startedAsForeground = intent?.getBooleanExtra(EXTRA_STARTED_AS_FOREGROUND, false) == true
        when (intent?.action) {
            ACTION_PLAY_PAUSE -> MediaPlaybackBridge.controlHandler?.onTogglePlayPause()
            ACTION_NEXT -> MediaPlaybackBridge.controlHandler?.onNext()
            ACTION_PREV -> MediaPlaybackBridge.controlHandler?.onPrev()
            ACTION_TOGGLE_LIKE -> MediaPlaybackBridge.controlHandler?.onToggleLike()
            ACTION_STOP -> {
                MediaPlaybackBridge.controlHandler?.onPause()
                if (startedAsForeground) ensureForegroundBeforeStop()
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }
        }
        syncFromBridge(startedAsForeground = startedAsForeground)
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep the foreground service alive if audio is actively playing so the current track
        // finishes and automatically advances to the next track even after swiping from Recents.
        val playing = MediaPlaybackBridge.latestSnapshot?.isPlaying == true
        if (!playing) {
            stopForegroundAndSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        runCatching { coverExecutor.shutdownNow() }
        releaseWakeLock()
        mediaSession?.apply {
            isActive = false
            release()
        }
        mediaSession = null
        isInForeground = false
        lastMetadataSnapshot = null
        lastMetadataArtwork = null
        lastNotificationSnapshot = null
        lastNotificationArtwork = null
        cachedCoverBitmap = null
        cachedCoverUrl = null
        requestedCoverUrl = null
        super.onDestroy()
    }

    private fun syncFromBridge(startedAsForeground: Boolean = false) {
        val snapshot = MediaPlaybackBridge.latestSnapshot
        if (snapshot == null) {
            if (startedAsForeground) ensureForegroundBeforeStop()
            stopForegroundAndSelf()
            return
        }
        ensureCoverLoaded(snapshot.coverUrl)
        val coverBitmap = if (!snapshot.coverUrl.isNullOrBlank() && snapshot.coverUrl == cachedCoverUrl) {
            cachedCoverBitmap
        } else {
            null
        }

        updateWakeLock(snapshot)
        updateMediaSession(snapshot, coverBitmap)
        val notificationChanged = snapshot.needsMediaNotificationUpdate(
            lastNotificationSnapshot,
            artworkChanged = coverBitmap !== lastNotificationArtwork,
        )
        if (!notificationChanged && (!snapshot.isPlaying || isInForeground) && (!startedAsForeground || isInForeground)) return
        val notification = buildNotification(snapshot, coverBitmap)

        val published = if (snapshot.isPlaying) {
            startForegroundCompat(notification)
        } else {
            // Android 8+ requires startForeground() to be called at least once after
            // Context.startForegroundService() before detaching/stopping, or it throws
            // ForegroundServiceDidNotStartInTimeException 5 seconds later.
            if (startedAsForeground && !isInForeground) {
                startForegroundCompat(notification)
            }
            if (isInForeground) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    stopForeground(STOP_FOREGROUND_DETACH)
                } else {
                    @Suppress("DEPRECATION")
                    stopForeground(false)
                }
                isInForeground = false
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.let { runCatching { it.notify(NOTIFICATION_ID, notification) }.isSuccess } ?: false
        }
        if (published) {
            lastNotificationSnapshot = snapshot
            lastNotificationArtwork = coverBitmap
        }
    }

    private fun ensureForegroundBeforeStop() {
        if (isInForeground) return
        ensureNotificationChannel()
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val fallback = builder
            .setSmallIcon(R.drawable.ic_notif_heart_outline)
            .setContentTitle("Ya Wave")
            .setOngoing(false)
            .build()
        startForegroundCompat(fallback)
    }

    private fun ensureCoverLoaded(coverUrl: String?) {
        if (coverUrl.isNullOrBlank()) {
            requestedCoverUrl = null
            return
        }
        if (coverUrl == cachedCoverUrl && cachedCoverBitmap != null) return
        if (coverUrl == requestedCoverUrl) return
        requestedCoverUrl = coverUrl

        runCatching {
            coverExecutor.execute {
                val bmp = downloadBitmap(coverUrl) ?: return@execute
                if (requestedCoverUrl != coverUrl) return@execute
                cachedCoverUrl = coverUrl
                cachedCoverBitmap = bmp
                mainHandler.post { activeInstance?.syncFromBridge() }
            }
        }
    }

    private fun downloadBitmap(urlStr: String): Bitmap? = runCatching {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 5_000
            readTimeout = 5_000
            instanceFollowRedirects = true
        }
        try {
            if (conn.responseCode in 200..299) {
                if (conn.contentLengthLong > MAX_COVER_BYTES) return@runCatching null
                val bytes = conn.inputStream.use { readBoundedBytes(it, MAX_COVER_BYTES) } ?: return@runCatching null
                decodeBoundedBitmap(bytes, MAX_COVER_DIM_PX)
            } else {
                null
            }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun readBoundedBytes(stream: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = stream.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) return null
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun decodeBoundedBitmap(bytes: ByteArray, maxDimPx: Int): Bitmap? {
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sampleSize = 1
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        while (maxDim / sampleSize > maxDimPx) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun startForegroundCompat(notification: Notification): Boolean =
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isInForeground = true
        }.isSuccess

    private fun stopForegroundAndSelf() {
        releaseWakeLock()
        if (isInForeground) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
            isInForeground = false
        } else {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            runCatching { nm?.cancel(NOTIFICATION_ID) }
        }
        stopSelf()
    }

    private fun updateWakeLock(snapshot: MediaPlaybackSnapshot) {
        val wl = wakeLock ?: return
        if (!snapshot.isPlaying) {
            releaseWakeLock()
            return
        }
        val shouldAcquire = !lastWakeLockPlaying || lastWakeLockTrackId != snapshot.trackId
        lastWakeLockPlaying = true
        lastWakeLockTrackId = snapshot.trackId
        if (shouldAcquire) {
            // Acquire transiently for playback start / track transitions; Android's audio pipeline
            // holds the wake lock during steady-state playback.
            runCatching { wl.acquire(WAKE_LOCK_TIMEOUT_MS) }
        }
    }

    private fun releaseWakeLock() {
        lastWakeLockPlaying = false
        lastWakeLockTrackId = null
        val wl = wakeLock ?: return
        if (wl.isHeld) {
            runCatching { wl.release() }
        }
    }

    private fun updateMediaSession(snapshot: MediaPlaybackSnapshot, coverBitmap: Bitmap?) {
        val session = mediaSession ?: return
        if (snapshot.needsMediaMetadataUpdate(
                lastMetadataSnapshot,
                artworkChanged = coverBitmap !== lastMetadataArtwork,
            )
        ) {
            val metadataBuilder = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, snapshot.title)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, snapshot.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, snapshot.artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST, snapshot.artist)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, snapshot.artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, snapshot.album)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, snapshot.durationMs)
            if (coverBitmap != null) {
                metadataBuilder.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, coverBitmap)
                metadataBuilder.putBitmap(MediaMetadata.METADATA_KEY_ART, coverBitmap)
                metadataBuilder.putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, coverBitmap)
            }
            session.setMetadata(metadataBuilder.build())
            lastMetadataSnapshot = snapshot
            lastMetadataArtwork = coverBitmap
        }

        val actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_SEEK_TO or
            PlaybackState.ACTION_STOP

        val stateCode = when {
            !snapshot.isPlaying -> PlaybackState.STATE_PAUSED
            snapshot.isBuffering -> PlaybackState.STATE_BUFFERING
            else -> PlaybackState.STATE_PLAYING
        }
        val speed = if (snapshot.isPlaying && !snapshot.isBuffering) {
            snapshot.playbackRate.takeIf { it.isFinite() && it > 0f }?.coerceIn(0.25f, 4f) ?: 1.0f
        } else {
            0.0f
        }
        val playbackState = PlaybackState.Builder()
            .setActions(actions)
            .setState(stateCode, snapshot.positionMs.coerceAtLeast(0L), speed)
            .build()
        session.setPlaybackState(playbackState)
    }

    private fun buildNotification(snapshot: MediaPlaybackSnapshot, coverBitmap: Bitmap?): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val prevAction = buildAction(
            iconRes = android.R.drawable.ic_media_previous,
            title = "Предыдущий",
            intent = serviceActionIntent(ACTION_PREV, 1),
        )
        val playPauseAction = buildAction(
            iconRes = if (snapshot.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
            title = if (snapshot.isPlaying) "Пауза" else "Воспроизвести",
            intent = serviceActionIntent(ACTION_PLAY_PAUSE, 2),
        )
        val nextAction = buildAction(
            iconRes = android.R.drawable.ic_media_next,
            title = "Следующий",
            intent = serviceActionIntent(ACTION_NEXT, 3),
        )
        val likeAction = buildAction(
            iconRes = if (snapshot.isLiked) R.drawable.ic_notif_heart_filled else R.drawable.ic_notif_heart_outline,
            title = if (snapshot.isLiked) "Убрать лайк" else "Нравится",
            intent = serviceActionIntent(ACTION_TOGGLE_LIKE, 4),
        )

        val style = Notification.MediaStyle()
            .setShowActionsInCompactView(0, 1, 2)
        mediaSession?.sessionToken?.let { style.setMediaSession(it) }

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setColorized(true)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        if (coverBitmap != null) {
            builder.setLargeIcon(coverBitmap)
        }

        return builder
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(snapshot.title.ifBlank { "Ya Wave" })
            .setContentText(snapshot.artist)
            .setSubText(snapshot.album.takeIf { it.isNotBlank() })
            .setContentIntent(contentPendingIntent)
            .setOngoing(snapshot.isPlaying)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(prevAction)
            .addAction(playPauseAction)
            .addAction(nextAction)
            .addAction(likeAction)
            .setStyle(style)
            .build()
    }

    private fun buildAction(iconRes: Int, title: String, intent: PendingIntent): Notification.Action =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Notification.Action.Builder(Icon.createWithResource(this, iconRes), title, intent).build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Action.Builder(iconRes, title, intent).build()
        }

    private fun serviceActionIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, MediaPlaybackService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Воспроизведение музыки",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Управление воспроизведением Ya Wave в фоне"
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "yawave_playback"
        private const val NOTIFICATION_ID = 1001
        private const val WAKE_LOCK_TIMEOUT_MS = 30_000L
        private const val MAX_COVER_BYTES = 8 * 1024 * 1024
        private const val MAX_COVER_DIM_PX = 512

        private const val ACTION_SYNC = "com.yawave.app.action.SYNC"
        private const val ACTION_PLAY_PAUSE = "com.yawave.app.action.PLAY_PAUSE"
        private const val ACTION_NEXT = "com.yawave.app.action.NEXT"
        private const val ACTION_PREV = "com.yawave.app.action.PREV"
        private const val ACTION_TOGGLE_LIKE = "com.yawave.app.action.TOGGLE_LIKE"
        private const val ACTION_STOP = "com.yawave.app.action.STOP"
        private const val EXTRA_STARTED_AS_FOREGROUND = "com.yawave.app.extra.STARTED_AS_FOREGROUND"

        @Volatile
        private var activeInstance: MediaPlaybackService? = null

        private val mainHandler = Handler(Looper.getMainLooper())

        fun sync(context: Context, snapshot: MediaPlaybackSnapshot?) {
            val running = activeInstance
            if (running != null) {
                mainHandler.post { activeInstance?.syncFromBridge() }
                return
            }
            if (snapshot == null || !snapshot.isPlaying) return
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, MediaPlaybackService::class.java).setAction(ACTION_SYNC)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    intent.putExtra(EXTRA_STARTED_AS_FOREGROUND, true)
                    appCtx.startForegroundService(intent)
                } else {
                    appCtx.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            val running = activeInstance
            if (running != null) {
                mainHandler.post { activeInstance?.stopForegroundAndSelf() }
                return
            }
            val appCtx = context.applicationContext
            runCatching {
                appCtx.stopService(Intent(appCtx, MediaPlaybackService::class.java))
            }
        }
    }
}
