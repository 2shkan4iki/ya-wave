package com.yawave.app.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.yawave.app.auth.createTokenStorage
import com.yawave.app.auth.currentEpochSeconds
import com.yawave.app.offline.atomicWriteBytes
import com.yawave.app.ui.assets.PlatformAssetStorage
import com.yawave.app.ui.i18n.stringsForLang
import com.yawave.app.ui.state.PersistedSettings
import com.yawave.app.ui.state.createAppSettingsStorage
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private const val NOTIF_LOG_TAG = "YaWaveNotifications"
private const val NOTIF_PREFS_NAME = "yawave_notifications_prefs"
private const val KEY_PERMISSION_ASKED = "post_notifications_asked"
private const val PERIODIC_WORK_NAME = "yawave_content_notifications_periodic"
private const val WORK_TAG = "yawave-content-notifications"

private const val CHANNEL_RELEASES = "yawave_notif_releases"
private const val CHANNEL_CONCERTS = "yawave_notif_concerts"
private const val CHANNEL_PODCASTS = "yawave_notif_podcasts"
private const val CHANNEL_RECOMMENDATIONS = "yawave_notif_recommendations"

private class AndroidNotificationSeenStore : NotificationSeenStore {
    private val mutex = Mutex()

    private fun filePath(uid: String) =
        PlatformAssetStorage.resolveConfigDir()
            .toPath()
            .resolve("notifications")
            .resolve("${sanitizeNotificationUidKey(uid)}.json")

    override suspend fun load(uid: String): NotificationSeenState = withContext(Dispatchers.IO) {
        mutex.withLock {
            val file = filePath(uid).toFile()
            val raw = runCatching {
                if (file.isFile && file.canRead()) file.readText(Charsets.UTF_8) else null
            }.getOrNull()
            NotificationSeenState.decodeOrDefault(raw)
        }
    }

    override suspend fun save(uid: String, state: NotificationSeenState) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val path = filePath(uid)
                val parent = path.parent ?: return@withLock
                val bytes = NotificationSeenState.encode(state).toByteArray(Charsets.UTF_8)
                runCatching {
                    atomicWriteBytes(parent, path.fileName.toString(), bytes)
                }
            }
        }
    }

    override suspend fun clear(uid: String) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                runCatching { filePath(uid).toFile().delete() }
            }
        }
    }
}

actual fun createNotificationSeenStore(): NotificationSeenStore = AndroidNotificationSeenStore()

/**
 * Bridge registered by [com.yawave.app.MainActivity] so toggling Notifications ON in Settings
 * can always request `POST_NOTIFICATIONS` on Android 13+ (independent of the one-shot playback prompt).
 */
object AndroidNotificationPermissionBridge {
    @Volatile
    private var requester: (((Boolean) -> Unit) -> Boolean)? = null

    fun register(handler: ((Boolean) -> Unit) -> Boolean) {
        requester = handler
    }

    fun unregister(handler: ((Boolean) -> Unit) -> Boolean) {
        if (requester === handler) {
            requester = null
        }
    }

    internal fun request(onResult: (Boolean) -> Unit): Boolean {
        val current = requester ?: return false
        return runCatching { current(onResult) }.getOrDefault(false)
    }
}

class ContentNotificationsWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        PlatformAssetStorage.init(applicationContext)
        return try {
            val result = withTimeout(TimeUnit.MINUTES.toMillis(2L)) {
                runContentNotificationsBackgroundWork()
            }
            if (result.skippedReason == "disabled" || result.skippedReason == "no-categories" || result.skippedReason == "no-account") {
                WorkManager.getInstance(applicationContext).cancelUniqueWork(PERIODIC_WORK_NAME)
            }
            Result.success()
        } catch (_: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Result.retry()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(NOTIF_LOG_TAG, "Content notification background check failed", error)
            Result.retry()
        }
    }
}

actual object PlatformLocalNotifications {
    private fun ensureChannels(context: Context, lang: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val strings = stringsForLang(lang)
        val channels = listOf(
            NotificationChannel(CHANNEL_RELEASES, strings.settingsNotifNewReleases, NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(CHANNEL_CONCERTS, strings.settingsNotifConcerts, NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(CHANNEL_PODCASTS, strings.settingsNotifPodcasts, NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(CHANNEL_RECOMMENDATIONS, strings.settingsNotifRecommendations, NotificationManager.IMPORTANCE_DEFAULT),
        )
        runCatching { manager.createNotificationChannels(channels) }
    }

    private fun channelIdFor(category: NotificationCategory): String = when (category) {
        NotificationCategory.NewReleases -> CHANNEL_RELEASES
        NotificationCategory.Concerts -> CHANNEL_CONCERTS
        NotificationCategory.Podcasts -> CHANNEL_PODCASTS
        NotificationCategory.Recommendations -> CHANNEL_RECOMMENDATIONS
    }

    private fun wasAskedBefore(context: Context): Boolean =
        context.getSharedPreferences(NOTIF_PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_PERMISSION_ASKED, false)

    private fun markAsked(context: Context) {
        context.getSharedPreferences(NOTIF_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PERMISSION_ASKED, true)
            .apply()
    }

    actual suspend fun permissionState(): NotificationPermissionState {
        val context = PlatformAssetStorage.contextOrNull() ?: return NotificationPermissionState.NotDetermined
        val notificationsEnabled = runCatching {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }.getOrDefault(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            return when {
                granted && notificationsEnabled -> NotificationPermissionState.Granted
                granted && !notificationsEnabled -> NotificationPermissionState.Denied
                wasAskedBefore(context) -> NotificationPermissionState.Denied
                else -> NotificationPermissionState.NotDetermined
            }
        }
        return if (notificationsEnabled) {
            NotificationPermissionState.Granted
        } else {
            NotificationPermissionState.Denied
        }
    }

    actual suspend fun requestPermission(): NotificationPermissionState {
        val context = PlatformAssetStorage.contextOrNull() ?: return NotificationPermissionState.NotDetermined
        val current = permissionState()
        if (current == NotificationPermissionState.Granted) return current
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return current
        }
        markAsked(context)
        return suspendCancellableCoroutine { cont ->
            val launched = AndroidNotificationPermissionBridge.request { granted ->
                val result = if (granted) {
                    NotificationPermissionState.Granted
                } else {
                    NotificationPermissionState.Denied
                }
                if (cont.isActive) cont.resume(result)
            }
            if (!launched && cont.isActive) {
                cont.resume(NotificationPermissionState.Denied)
            }
        }
    }

    actual fun openSystemSettings(): Boolean {
        val context = PlatformAssetStorage.contextOrNull() ?: return false
        return runCatching {
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                }
            } else {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                }
            }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    actual fun show(payload: LocalNotificationPayload): Boolean {
        val context = PlatformAssetStorage.contextOrNull() ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        val lang = runCatching { createAppSettingsStorage().load().lang }.getOrDefault("ru")
        ensureChannels(context, lang)
        val channelId = channelIdFor(payload.category)
        val smallIcon = context.resources
            .getIdentifier("ic_launcher_monochrome", "drawable", context.packageName)
            .takeIf { it != 0 }
            ?: android.R.drawable.ic_dialog_info

        val contentIntent = payload.deepLinkUrl?.takeIf { it.isNotBlank() }?.let { url ->
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                setPackage(context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            PendingIntent.getActivity(
                context,
                payload.id.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(smallIcon)
            .setContentTitle(payload.title)
            .setContentText(payload.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(payload.body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .apply {
                if (contentIntent != null) setContentIntent(contentIntent)
            }
            .build()

        return runCatching {
            NotificationManagerCompat.from(context).notify(payload.id.hashCode(), notification)
            true
        }.getOrElse { error ->
            Log.w(NOTIF_LOG_TAG, "Failed to post local notification", error)
            false
        }
    }

    actual fun refreshBackgroundSchedule(settings: PersistedSettings) {
        val context = PlatformAssetStorage.contextOrNull() ?: return
        val normalized = settings.normalized()
        ensureChannels(context, normalized.lang)
        val manager = runCatching { WorkManager.getInstance(context) }.getOrNull() ?: return
        val session = runCatching { createTokenStorage().loadSession() }.getOrNull()
        val hasAccount = session != null &&
            session.accessToken.isNotBlank() &&
            session.accountStatus?.account?.uid?.let { it > 0L } == true &&
            session.expiresAtEpochSec?.let { it > currentEpochSeconds() } != false
        if (!normalized.notificationsEnabled || !normalized.hasAnyNotificationCategoryEnabled() || normalized.offlineMode || !hasAccount) {
            runCatching { manager.cancelUniqueWork(PERIODIC_WORK_NAME) }
            return
        }
        val intervalMinutes = normalized.notificationsCheckIntervalMinutes.toLong().coerceAtLeast(15L)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<ContentNotificationsWorker>(intervalMinutes, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
            .addTag(WORK_TAG)
            .build()
        runCatching {
            manager.enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        }.onFailure { error ->
            Log.w(NOTIF_LOG_TAG, "Failed to schedule content notifications worker", error)
        }
    }

    actual fun cancelBackgroundSchedule() {
        val context = PlatformAssetStorage.contextOrNull() ?: return
        runCatching {
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_WORK_NAME)
        }
    }
}
