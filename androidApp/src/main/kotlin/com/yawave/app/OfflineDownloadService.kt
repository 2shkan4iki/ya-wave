package com.yawave.app

import android.app.ForegroundServiceStartNotAllowedException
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
    private val lockTimeoutRunnable = Runnable { releaseLocks() }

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
                cancelledByUser = true
                OfflineDownloadBridge.cancelHandler?.invoke()
                ensureForegroundBeforeStop()
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                ensureForegroundBeforeStop()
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

    override fun onTimeout(startId: Int, fgsType: Int) {
        OfflineDownloadBridge.cancelHandler?.invoke()
        stopForegroundAndSelf()
    }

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
            ensureForegroundBeforeStop()
            stopForegroundAndSelf()
            return
        }
        acquireLocks()
        val notification = buildNotification(snapshot)
        startForegroundCompat(notification)
    }

    private fun ensureForegroundBeforeStop() {
        if (!isInForeground) {
            startForegroundCompat(buildFallbackStopNotification())
        }
    }

    private fun buildFallbackStopNotification(): Notification {
        ensureNotificationChannel()
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Загрузка завершена")
            .setOngoing(false)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .build()
    }

    private fun acquireLocks() {
        runCatching {
            wakeLock?.acquire(LOCK_TIMEOUT_MS)
        }
        runCatching {
            val wifi = wifiLock
            if (wifi != null && !wifi.isHeld) {
                wifi.acquire()
            }
        }
        mainHandler.removeCallbacks(lockTimeoutRunnable)
        mainHandler.postDelayed(lockTimeoutRunnable, LOCK_TIMEOUT_MS)
    }

    private fun releaseLocks() {
        mainHandler.removeCallbacks(lockTimeoutRunnable)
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
            Intent(
                Intent.ACTION_VIEW,
                android.net.Uri.parse("yandexmusic://offline"),
                this,
                MainActivity::class.java,
            ).apply {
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
        val isIndeterminate = snapshot.overallProgress <= 0f && completed == 0

        val title = if (total > 1) {
            "Скачивание треков ($completed/$total)"
        } else {
            "Скачивание трека"
        }
        val text = listOf(snapshot.currentTrackArtist.trim(), snapshot.currentTrackTitle.trim())
            .filter { it.isNotEmpty() }
            .joinToString(" — ")
            .ifEmpty { if (isIndeterminate) "Подготовка..." else "$percent%" }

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
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)

        if (isIndeterminate) {
            builder.setProgress(0, 0, true)
        } else {
            builder
                .setSubText("$percent%")
                .setProgress(100, percent, false)
        }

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
        ensureNotificationChannels(this)
    }

    companion object {
        private const val CHANNEL_ID = "yawave_offline_download"
        private const val CHANNEL_COMPLETE_ID = "yawave_offline_download_complete"
        private const val NOTIFICATION_ID = 4102
        private const val COMPLETION_NOTIFICATION_ID = 4103
        private const val LOCK_TIMEOUT_MS = 30 * 60 * 1000L

        const val ACTION_SYNC = "com.yawave.app.action.DOWNLOAD_SYNC"
        const val ACTION_CANCEL = "com.yawave.app.action.DOWNLOAD_CANCEL"
        const val ACTION_STOP = "com.yawave.app.action.DOWNLOAD_STOP"

        private val mainHandler = Handler(Looper.getMainLooper())

        @Volatile
        private var activeInstance: OfflineDownloadService? = null

        @Volatile
        private var cancelledByUser: Boolean = false

        private fun ensureNotificationChannels(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val progressChannel = NotificationChannel(
                    CHANNEL_ID,
                    "Загрузка треков",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "Фоновая загрузка треков для офлайн-прослушивания"
                    setShowBadge(false)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
                nm.createNotificationChannel(progressChannel)
            }
            if (nm.getNotificationChannel(CHANNEL_COMPLETE_ID) == null) {
                val completeChannel = NotificationChannel(
                    CHANNEL_COMPLETE_ID,
                    "Завершение загрузки",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = "Уведомления о завершении скачивания треков"
                    setShowBadge(true)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
                nm.createNotificationChannel(completeChannel)
            }
        }

        private fun postCompletionNotification(context: Context, snapshot: OfflineDownloadSnapshot) {
            ensureNotificationChannels(context)
            val contentIntent = PendingIntent.getActivity(
                context,
                2,
                Intent(
                    Intent.ACTION_VIEW,
                    android.net.Uri.parse("yandexmusic://offline"),
                    context,
                    MainActivity::class.java,
                ).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val title = if (snapshot.completedCount == 1 && snapshot.totalCount <= 1) {
                "Трек скачан"
            } else {
                "Загрузка завершена"
            }
            val trackLabel = listOf(snapshot.currentTrackArtist.trim(), snapshot.currentTrackTitle.trim())
                .filter { it.isNotEmpty() }
                .joinToString(" — ")
            val text = if (snapshot.completedCount == 1 && trackLabel.isNotEmpty()) {
                trackLabel
            } else {
                "Скачано треков: ${snapshot.completedCount}"
            }

            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(context, CHANNEL_COMPLETE_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(context)
            }

            val notification = builder
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_STATUS)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .build()

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.notify(COMPLETION_NOTIFICATION_ID, notification)
        }

        fun sync(context: Context, snapshot: OfflineDownloadSnapshot?) {
            val appCtx = context.applicationContext
            mainHandler.post {
                val running = activeInstance
                if (snapshot == null || !snapshot.isActive) {
                    if (running != null) {
                        running.stopForegroundAndSelf()
                    } else {
                        val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                        nm?.cancel(NOTIFICATION_ID)
                    }
                    if (snapshot != null && snapshot.completedCount > 0 && !cancelledByUser) {
                        postCompletionNotification(appCtx, snapshot)
                    }
                    cancelledByUser = false
                    return@post
                }
                cancelledByUser = false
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
                } catch (e: Throwable) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is ForegroundServiceStartNotAllowedException) {
                        return@post
                    }
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                        runCatching { appCtx.startService(intent) }
                    }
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
