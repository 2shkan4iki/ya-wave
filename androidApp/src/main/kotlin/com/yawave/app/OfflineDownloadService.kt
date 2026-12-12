package com.yawave.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import com.yawave.app.network.OfflineDownloadBridge
import com.yawave.app.network.OfflineDownloadSnapshot
import kotlin.math.roundToInt

/**
 * Foreground service that keeps offline track downloads running when the screen turns off,
 * the user leaves the app, or swipes it from Recents.
 */
class OfflineDownloadService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var isInForeground: Boolean = false

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        ensureNotificationChannel()

        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "YaWave:OfflineDownload")?.apply {
            setReferenceCounted(false)
        }

        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val wifiMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            @Suppress("DEPRECATION")
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        wifiLock = runCatching {
            wm?.createWifiLock(wifiMode, "YaWave:OfflineDownloadWifi")?.apply {
                setReferenceCounted(false)
            }
        }.getOrNull()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                OfflineDownloadBridge.cancelHandler?.invoke()
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }
        }
        syncFromBridge()
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val active = OfflineDownloadBridge.latestSnapshot?.isActive == true
        if (!active) {
            stopForegroundAndSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        releaseLocks()
        isInForeground = false
        super.onDestroy()
    }

    private fun syncFromBridge() {
        val snapshot = OfflineDownloadBridge.latestSnapshot
        if (snapshot == null || !snapshot.isActive) {
            stopForegroundAndSelf()
            return
        }
        acquireLocks()
        val notification = buildNotification(snapshot)
        startForegroundCompat(notification)
    }

    private fun acquireLocks() {
        runCatching {
            wakeLock?.acquire(30 * 60 * 1000L)
        }
        runCatching {
            val wifi = wifiLock
            if (wifi != null && !wifi.isHeld) {
                wifi.acquire()
            }
        }
    }

    private fun releaseLocks() {
        runCatching {
            val wl = wakeLock
            if (wl != null && wl.isHeld) {
                wl.release()
            }
        }
        runCatching {
            val wifi = wifiLock
            if (wifi != null && wifi.isHeld) {
                wifi.release()
            }
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (!isInForeground) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
                isInForeground = true
                return
            } catch (_: Throwable) {
                // Fall back to regular notification if Android blocks foreground start from background.
            }
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.notify(NOTIFICATION_ID, notification)
    }

    private fun stopForegroundAndSelf() {
        releaseLocks()
        if (isInForeground) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
            isInForeground = false
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.cancel(NOTIFICATION_ID)
        stopSelf()
    }

    private fun buildNotification(snapshot: OfflineDownloadSnapshot): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val cancelIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, OfflineDownloadService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val total = snapshot.totalCount.coerceAtLeast(snapshot.completedCount + snapshot.activeCount).coerceAtLeast(1)
        val completed = snapshot.completedCount.coerceIn(0, total)
        val percent = (snapshot.overallProgress * 100f).roundToInt().coerceIn(0, 100)

        val title = if (total > 1) {
            "Скачивание треков ($completed/$total)"
        } else {
            "Скачивание трека"
        }
        val text = listOf(snapshot.currentTrackArtist.trim(), snapshot.currentTrackTitle.trim())
            .filter { it.isNotEmpty() }
            .joinToString(" — ")
            .ifEmpty { "$percent%" }

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        builder
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setSubText("$percent%")
            .setProgress(100, percent, false)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            builder.addAction(
                Notification.Action.Builder(
                    null,
                    "Остановить",
                    cancelIntent,
                ).build(),
            )
        }

        return builder.build()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Загрузка треков",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Фоновая загрузка треков для офлайн-прослушивания"
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "yawave_offline_download"
        private const val NOTIFICATION_ID = 4102

        const val ACTION_SYNC = "com.yawave.app.action.DOWNLOAD_SYNC"
        const val ACTION_CANCEL = "com.yawave.app.action.DOWNLOAD_CANCEL"
        const val ACTION_STOP = "com.yawave.app.action.DOWNLOAD_STOP"

        private val mainHandler = Handler(Looper.getMainLooper())

        @Volatile
        private var activeInstance: OfflineDownloadService? = null

        fun sync(context: Context, snapshot: OfflineDownloadSnapshot?) {
            val appCtx = context.applicationContext
            mainHandler.post {
                val running = activeInstance
                if (snapshot == null || !snapshot.isActive) {
                    running?.stopForegroundAndSelf()
                    return@post
                }
                if (running != null) {
                    running.syncFromBridge()
                    return@post
                }
                val intent = Intent(appCtx, OfflineDownloadService::class.java).setAction(ACTION_SYNC)
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        appCtx.startForegroundService(intent)
                    } else {
                        appCtx.startService(intent)
                    }
                } catch (_: Throwable) {
                    runCatching { appCtx.startService(intent) }
                }
            }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            mainHandler.post {
                val running = activeInstance
                if (running != null) {
                    running.stopForegroundAndSelf()
                } else {
                    val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    nm?.cancel(NOTIFICATION_ID)
                }
            }
        }
    }
}
