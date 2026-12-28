package com.yawave.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.yawave.app.MainActivity
import com.yawave.app.R
import com.yawave.app.audio.MediaPlaybackSnapshot
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

internal enum class WidgetSize {
    Large,
    Medium,
    Small,
}

/**
 * Coordinates updates across Large (4x2), Medium (4x1), and Small (2x2) home screen widgets,
 * including asynchronous rounded artwork fetching with safe downsampling.
 */
object WidgetUpdater {
    private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "YaWaveWidgetArt").apply { isDaemon = true }
    }
    private val inFlightFetches = ConcurrentHashMap.newKeySet<String>()
    private val playbackLock = Any()

    @Volatile
    private var hasPublishedPlayback = false

    @Volatile
    private var lastPublishedPlaybackKey: WidgetPlaybackState? = null

    private val tileViewIds = intArrayOf(
        R.id.widget_tile_0,
        R.id.widget_tile_1,
        R.id.widget_tile_2,
        R.id.widget_tile_3,
        R.id.widget_tile_4,
    )

    fun onPlaybackUpdated(context: Context, snapshot: MediaPlaybackSnapshot?) {
        val appCtx = context.applicationContext
        val nextKey = snapshot?.let {
            WidgetPlaybackState(
                trackId = it.trackId,
                title = it.title,
                artist = it.artist,
                coverUrl = it.coverUrl?.takeIf { url -> url.isNotBlank() },
                isPlaying = it.isPlaying,
                isLiked = it.isLiked,
            )
        }
        val changed = synchronized(playbackLock) {
            if (hasPublishedPlayback && lastPublishedPlaybackKey == nextKey) {
                false
            } else {
                hasPublishedPlayback = true
                lastPublishedPlaybackKey = nextKey
                WidgetStateStore.savePlayback(appCtx, snapshot)
                true
            }
        }
        if (!changed) return
        updateAllWidgets(appCtx)
    }

    fun onQuickItemsUpdated(context: Context, items: List<WidgetQuickItem>) {
        val appCtx = context.applicationContext
        WidgetStateStore.saveQuickItems(appCtx, items)
        updateAllWidgets(appCtx)
    }

    fun updateAllWidgets(context: Context) {
        val appCtx = context.applicationContext
        ioExecutor.execute {
            updateAllWidgetsNow(appCtx)
        }
    }

    private fun updateAllWidgetsNow(appCtx: Context) {
        val manager = AppWidgetManager.getInstance(appCtx)
        val largeIds = manager.getAppWidgetIds(ComponentName(appCtx, YaWaveWidgetLargeProvider::class.java))
        val mediumIds = manager.getAppWidgetIds(ComponentName(appCtx, YaWaveWidgetMediumProvider::class.java))
        val smallIds = manager.getAppWidgetIds(ComponentName(appCtx, YaWaveWidgetSmallProvider::class.java))

        if (largeIds.isEmpty() && mediumIds.isEmpty() && smallIds.isEmpty()) {
            return
        }

        if (largeIds.isNotEmpty()) {
            updateProviderNow(appCtx, manager, largeIds, WidgetSize.Large)
        }
        if (mediumIds.isNotEmpty()) {
            updateProviderNow(appCtx, manager, mediumIds, WidgetSize.Medium)
        }
        if (smallIds.isNotEmpty()) {
            updateProviderNow(appCtx, manager, smallIds, WidgetSize.Small)
        }
    }

    internal fun updateProvider(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
        size: WidgetSize,
    ) {
        if (appWidgetIds.isEmpty()) return
        val appCtx = context.applicationContext
        val idsCopy = appWidgetIds.copyOf()
        ioExecutor.execute {
            updateProviderNow(appCtx, appWidgetManager, idsCopy, size)
        }
    }

    private fun updateProviderNow(
        appCtx: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
        size: WidgetSize,
    ) {
        val playback = WidgetStateStore.loadPlayback(appCtx)
        val quickItems = resolveQuickItems(appCtx)

        val views = when (size) {
            WidgetSize.Large -> buildLargeViews(appCtx, playback, quickItems)
            WidgetSize.Medium -> buildMediumViews(appCtx, playback)
            WidgetSize.Small -> buildSmallViews(appCtx, playback)
        }

        runCatching {
            appWidgetManager.updateAppWidget(appWidgetIds, views)
        }
    }

    private fun resolveQuickItems(context: Context): List<WidgetQuickItem> {
        val persisted = WidgetStateStore.loadQuickItems(context)
        if (persisted.isNotEmpty()) return persisted
        return listOf(
            WidgetQuickItem(
                id = "wave",
                title = context.getString(R.string.widget_quick_wave),
                target = "wave",
                coverUrl = null,
                kind = "wave",
            ),
            WidgetQuickItem(
                id = "likes",
                title = context.getString(R.string.widget_quick_likes),
                target = "likes",
                coverUrl = null,
                kind = "likes",
            ),
        )
    }

    private fun buildLargeViews(
        context: Context,
        playback: WidgetPlaybackState,
        quickItems: List<WidgetQuickItem>,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_yawave_large)
        bindCommonTrackAndControls(context, views, playback, includeText = true)
        bindQuickTiles(context, views, quickItems)
        return views
    }

    private fun buildMediumViews(
        context: Context,
        playback: WidgetPlaybackState,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_yawave_medium)
        bindCommonTrackAndControls(context, views, playback, includeText = true)
        return views
    }

    private fun buildSmallViews(
        context: Context,
        playback: WidgetPlaybackState,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_yawave_small)
        bindCommonTrackAndControls(context, views, playback, includeText = false)
        return views
    }

    private fun bindCommonTrackAndControls(
        context: Context,
        views: RemoteViews,
        playback: WidgetPlaybackState,
        includeText: Boolean,
    ) {
        val openAppPi = createOpenAppPendingIntent(context)
        views.setOnClickPendingIntent(R.id.widget_cover, openAppPi)

        if (includeText) {
            views.setOnClickPendingIntent(R.id.widget_header_row, openAppPi)
            val titleText = playback.title.ifBlank { context.getString(R.string.widget_default_title) }
            val artistText = playback.artist.ifBlank { context.getString(R.string.widget_default_artist) }
            views.setTextViewText(R.id.widget_title, titleText)
            views.setTextViewText(R.id.widget_artist, artistText)
        }

        // Main album artwork
        val coverUrl = playback.coverUrl
        if (!coverUrl.isNullOrBlank()) {
            val cached = WidgetStateStore.getCachedBitmap(context, coverUrl, WidgetStateStore.COVER_SIZE_PX)
            if (cached != null) {
                views.setImageViewBitmap(R.id.widget_cover, cached)
            } else {
                views.setImageViewResource(R.id.widget_cover, R.drawable.ic_widget_placeholder)
                enqueueBitmapFetch(
                    context = context,
                    url = coverUrl,
                    sizePx = WidgetStateStore.COVER_SIZE_PX,
                    cornerRadiusRatio = 0.1875f, // 12dp / 64dp
                )
            }
        } else {
            views.setImageViewResource(R.id.widget_cover, R.drawable.ic_widget_placeholder)
        }

        // Controls
        views.setImageViewResource(
            R.id.widget_btn_like,
            if (playback.isLiked) R.drawable.ic_widget_heart_filled else R.drawable.ic_widget_heart_outline,
        )
        views.setImageViewResource(
            R.id.widget_btn_play_pause,
            if (playback.isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
        )
        views.setImageViewResource(R.id.widget_btn_next, R.drawable.ic_widget_next)

        views.setOnClickPendingIntent(
            R.id.widget_btn_like,
            createActionPendingIntent(context, WidgetActionReceiver.ACTION_TOGGLE_LIKE, REQ_LIKE),
        )
        views.setOnClickPendingIntent(
            R.id.widget_btn_play_pause,
            createActionPendingIntent(context, WidgetActionReceiver.ACTION_PLAY_PAUSE, REQ_PLAY_PAUSE),
        )
        views.setOnClickPendingIntent(
            R.id.widget_btn_next,
            createActionPendingIntent(context, WidgetActionReceiver.ACTION_NEXT, REQ_NEXT),
        )
    }

    private fun bindQuickTiles(
        context: Context,
        views: RemoteViews,
        quickItems: List<WidgetQuickItem>,
    ) {
        for (i in tileViewIds.indices) {
            val viewId = tileViewIds[i]
            val item = quickItems.getOrNull(i)
            if (item == null) {
                views.setViewVisibility(viewId, View.INVISIBLE)
                continue
            }
            views.setViewVisibility(viewId, View.VISIBLE)
            views.setContentDescription(viewId, item.title.ifBlank { context.getString(R.string.app_name) })

            val coverUrl = item.coverUrl
            if (!coverUrl.isNullOrBlank()) {
                val cached = WidgetStateStore.getCachedBitmap(context, coverUrl, WidgetStateStore.TILE_SIZE_PX)
                if (cached != null) {
                    views.setImageViewBitmap(viewId, cached)
                } else {
                    views.setImageViewBitmap(viewId, fallbackTileFor(item))
                    enqueueBitmapFetch(
                        context = context,
                        url = coverUrl,
                        sizePx = WidgetStateStore.TILE_SIZE_PX,
                        cornerRadiusRatio = 0.18f, // ~10dp / 54dp
                    )
                }
            } else {
                views.setImageViewBitmap(viewId, fallbackTileFor(item))
            }

            views.setOnClickPendingIntent(
                viewId,
                createPlayTargetPendingIntent(context, item.target, item.title, REQ_TILE_BASE + i),
            )
        }
    }

    private fun fallbackTileFor(item: WidgetQuickItem) = when (item.kind) {
        "wave" -> WidgetStateStore.waveTileBitmap()
        "likes" -> WidgetStateStore.likesTileBitmap()
        else -> WidgetStateStore.fallbackTileBitmap()
    }

    private fun enqueueBitmapFetch(
        context: Context,
        url: String,
        sizePx: Int,
        cornerRadiusRatio: Float,
    ) {
        val fetchKey = "$sizePx:$url"
        if (!inFlightFetches.add(fetchKey)) return
        val appCtx = context.applicationContext
        ioExecutor.execute {
            try {
                val downloaded = WidgetStateStore.fetchAndCacheBitmap(appCtx, url, sizePx, cornerRadiusRatio)
                if (downloaded != null) {
                    updateAllWidgetsNow(appCtx)
                }
            } finally {
                inFlightFetches.remove(fetchKey)
            }
        }
    }

    private fun createOpenAppPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            REQ_OPEN_APP,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun createActionPendingIntent(context: Context, action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, WidgetActionReceiver::class.java).apply {
            this.action = action
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun createPlayTargetPendingIntent(
        context: Context,
        target: String,
        title: String,
        requestCode: Int,
    ): PendingIntent {
        val intent = Intent(context, WidgetActionReceiver::class.java).apply {
            action = WidgetActionReceiver.ACTION_PLAY_TARGET
            putExtra(WidgetActionReceiver.EXTRA_TARGET, target)
            putExtra(WidgetActionReceiver.EXTRA_TITLE, title)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private const val REQ_OPEN_APP = 100
    private const val REQ_LIKE = 101
    private const val REQ_PLAY_PAUSE = 102
    private const val REQ_NEXT = 103
    private const val REQ_TILE_BASE = 200
}
