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
import androidx.core.content.ContextCompat

/**
 * Foreground service that keeps multi-device listening room sockets and synchronization alive
 * when the screen turns off or the app moves to the background.
 */
class SyncForegroundService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var isInForeground: Boolean = false
    private val wakeLockRenewRunnable = object : Runnable {
        override fun run() {
            if (!shouldBeRunning || !isInForeground || activeRoomTitle.isNullOrBlank()) {
                releaseLocks()
                return
            }
            acquireLocks()
        }
    }

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        ensureNotificationChannel()

        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "YaWave:SyncSession")?.apply {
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
            wm?.createWifiLock(wifiMode, "YaWave:SyncWifi")?.apply {
                setReferenceCounted(false)
            }
        }.getOrNull()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP || !shouldBeRunning) {
            val roomTitle = intent?.getStringExtra(EXTRA_ROOM_TITLE).orEmpty()
            val isHost = intent?.getBooleanExtra(EXTRA_IS_HOST, false) == true
            if (!isInForeground) {
                startForegroundCompat(buildNotification(roomTitle, isHost))
            }
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        val roomTitle = intent?.getStringExtra(EXTRA_ROOM_TITLE) ?: activeRoomTitle.orEmpty()
        val isHost = intent?.getBooleanExtra(EXTRA_IS_HOST, activeIsHost) ?: activeIsHost
        if (roomTitle.isNotBlank()) {
            acquireLocks()
        } else {
            releaseLocks()
        }
        val notification = buildNotification(roomTitle, isHost)
        if (!startForegroundCompat(notification)) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            runCatching { nm?.notify(NOTIFICATION_ID, notification) }
        }
        return START_NOT_STICKY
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

    private fun acquireLocks() {
        mainHandler.removeCallbacks(wakeLockRenewRunnable)
        runCatching {
            wakeLock?.acquire(WAKE_LOCK_TIMEOUT_MS)
        }
        runCatching {
            val wifi = wifiLock
            if (wifi != null && !wifi.isHeld) {
                wifi.acquire()
            }
        }
        if (shouldBeRunning && !activeRoomTitle.isNullOrBlank()) {
            mainHandler.postDelayed(wakeLockRenewRunnable, WAKE_LOCK_RENEW_INTERVAL_MS)
        }
    }

    private fun releaseLocks() {
        mainHandler.removeCallbacks(wakeLockRenewRunnable)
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

    private fun startForegroundCompat(notification: Notification): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
                )
                isInForeground = true
                return true
            } catch (_: SecurityException) {
                // Fall back to mediaPlayback when connectedDevice runtime permissions are not granted yet.
            } catch (_: Throwable) {
                return false
            }
        }
        return runCatching {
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
        runCatching { nm?.cancel(NOTIFICATION_ID) }
        stopSelf()
    }

    private fun buildNotification(roomTitle: String, isHost: Boolean): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val title = roomTitle.ifBlank { "Совместное прослушивание" }
        val text = if (isHost) "Комната активна (хост)" else "Подключено к комнате"

        return builder
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(contentPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .build()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Совместное прослушивание",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Поддержание синхронизации комнаты Ya Wave в фоне"
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "yawave_sync_session"
        private const val NOTIFICATION_ID = 4104
        private const val WAKE_LOCK_TIMEOUT_MS = 30L * 60L * 1000L
        private const val WAKE_LOCK_RENEW_INTERVAL_MS = 25L * 60L * 1000L

        private const val ACTION_START = "com.yawave.app.action.SYNC_SESSION_START"
        private const val ACTION_STOP = "com.yawave.app.action.SYNC_SESSION_STOP"
        private const val EXTRA_ROOM_TITLE = "room_title"
        private const val EXTRA_IS_HOST = "is_host"

        private val mainHandler = Handler(Looper.getMainLooper())

        @Volatile
        private var activeInstance: SyncForegroundService? = null

        @Volatile
        private var shouldBeRunning: Boolean = false

        @Volatile
        private var activeRoomTitle: String? = null

        @Volatile
        private var activeIsHost: Boolean = false

        fun start(context: Context, roomTitle: String, isHost: Boolean) {
            shouldBeRunning = true
            activeRoomTitle = roomTitle
            activeIsHost = isHost
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, SyncForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_ROOM_TITLE, roomTitle)
                putExtra(EXTRA_IS_HOST, isHost)
            }
            runCatching {
                ContextCompat.startForegroundService(appCtx, intent)
            }
        }

        fun stop(context: Context) {
            shouldBeRunning = false
            activeRoomTitle = null
            activeIsHost = false
            val running = activeInstance
            if (running != null) {
                mainHandler.post { activeInstance?.stopForegroundAndSelf() }
                return
            }
            val appCtx = context.applicationContext
            runCatching {
                appCtx.stopService(Intent(appCtx, SyncForegroundService::class.java))
            }
        }
    }
}
