package com.yawave.app.notifications

import com.yawave.app.auth.createTokenStorage
import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.auth.currentEpochSeconds
import com.yawave.app.ui.state.PersistedSettings
import com.yawave.app.ui.state.createAppSettingsStorage
import kotlin.coroutines.resume
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import platform.Foundation.NSThread
import platform.Foundation.NSURL
import platform.Foundation.NSUserDefaults
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionBadge
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNAuthorizationStatusAuthorized
import platform.UserNotifications.UNAuthorizationStatusDenied
import platform.UserNotifications.UNAuthorizationStatusEphemeral
import platform.UserNotifications.UNAuthorizationStatusNotDetermined
import platform.UserNotifications.UNAuthorizationStatusProvisional
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNTimeIntervalNotificationTrigger
import platform.UserNotifications.UNUserNotificationCenter
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

private class IosNotificationSeenStore : NotificationSeenStore {
    private val mutex = Mutex()

    private fun key(uid: String): String = "yawave_notif_seen_${sanitizeNotificationUidKey(uid)}"

    override suspend fun load(uid: String): NotificationSeenState = mutex.withLock {
        val raw = NSUserDefaults.standardUserDefaults.stringForKey(key(uid))
        NotificationSeenState.decodeOrDefault(raw)
    }

    override suspend fun save(uid: String, state: NotificationSeenState) {
        mutex.withLock {
            NSUserDefaults.standardUserDefaults.setObject(
                NotificationSeenState.encode(state),
                forKey = key(uid),
            )
        }
    }

    override suspend fun clear(uid: String) {
        mutex.withLock {
            NSUserDefaults.standardUserDefaults.removeObjectForKey(key(uid))
        }
    }
}

actual fun createNotificationSeenStore(): NotificationSeenStore = IosNotificationSeenStore()

interface IosNotificationRefreshHandler {
    fun schedule(earliestBeginEpochSeconds: Double)
    fun cancel()
}

interface IosNotificationRefreshCompletionHandler {
    fun completed(success: Boolean)
}

class IosNotificationRefreshRun internal constructor(private val job: Job) {
    fun cancel() = job.cancel()
}

/**
 * Native BGAppRefreshTask bridge for sideloading-safe local content notifications.
 * Uses only UNUserNotificationCenter + BGAppRefreshTask (no APNs / push entitlements).
 */
object IosNotificationRefreshBridge {
    private const val RUN_TIMEOUT_MS = 25_000L
    private const val MINIMUM_DELAY_MS = 15L * 60L * 1_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var handler: IosNotificationRefreshHandler? = null
    private var generation = 0L
    private var planningJob: Job? = null
    private var activeJob: Job? = null

    fun register(handler: IosNotificationRefreshHandler?) {
        dispatch_async(dispatch_get_main_queue()) {
            this.handler = handler
            refreshOnMain()
        }
    }

    fun refresh() {
        dispatch_async(dispatch_get_main_queue()) { refreshOnMain() }
    }

    fun cancel() {
        dispatch_async(dispatch_get_main_queue()) {
            generation++
            planningJob?.cancel()
            planningJob = null
            activeJob?.cancel()
            handler?.cancel()
        }
    }

    /** Called by the native BGAppRefreshTask launch handler on the main queue. */
    fun start(completion: IosNotificationRefreshCompletionHandler): IosNotificationRefreshRun {
        activeJob?.cancel()
        var success = false
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = withTimeout(RUN_TIMEOUT_MS) {
                    runContentNotificationsBackgroundWork()
                }
                success = result.skippedReason == null || result.skippedReason == "offline"
            } catch (_: CancellationException) {
                // Task expired or cancelled.
            } catch (_: Throwable) {
                // Native BGAppRefreshTask must always receive its completion callback.
            }
        }
        activeJob = job
        job.invokeOnCompletion { cause ->
            val finish = {
                if (activeJob === job) {
                    activeJob = null
                }
                completion.completed(success && cause == null)
            }
            if (NSThread.isMainThread) {
                finish()
            } else {
                dispatch_async(dispatch_get_main_queue()) {
                    finish()
                }
            }
        }
        val run = IosNotificationRefreshRun(job)
        job.start()
        return run
    }

    private fun refreshOnMain() {
        val requestedGeneration = ++generation
        planningJob?.cancel()
        planningJob = scope.launch {
            val earliestBeginMs = try {
                computeNextBeginMs()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            if (generation != requestedGeneration) return@launch
            if (earliestBeginMs == null) {
                activeJob?.cancel()
                handler?.cancel()
            } else {
                handler?.schedule(earliestBeginMs / 1_000.0)
            }
        }
    }

    private fun computeNextBeginMs(): Long? {
        val settings = createAppSettingsStorage().load().normalized()
        if (!settings.notificationsEnabled || !settings.hasAnyNotificationCategoryEnabled() || settings.offlineMode) {
            return null
        }
        val session = createTokenStorage().loadSession() ?: return null
        val uid = session.accountStatus?.account?.uid?.takeIf { it > 0L }?.toString() ?: return null
        if (uid.isBlank() || session.accessToken.isBlank()) return null
        if (session.expiresAtEpochSec?.let { it <= currentEpochSeconds() } == true) return null
        val intervalMs = settings.notificationsCheckIntervalMinutes.toLong() * 60L * 1_000L
        return currentEpochMillis() + intervalMs.coerceAtLeast(MINIMUM_DELAY_MS)
    }
}

actual object PlatformLocalNotifications {
    actual suspend fun permissionState(): NotificationPermissionState =
        suspendCancellableCoroutine { cont ->
            UNUserNotificationCenter.currentNotificationCenter().getNotificationSettingsWithCompletionHandler { settings ->
                val state = when (settings?.authorizationStatus) {
                    UNAuthorizationStatusAuthorized,
                    UNAuthorizationStatusProvisional,
                    UNAuthorizationStatusEphemeral, -> NotificationPermissionState.Granted
                    UNAuthorizationStatusDenied -> NotificationPermissionState.Denied
                    UNAuthorizationStatusNotDetermined -> NotificationPermissionState.NotDetermined
                    else -> NotificationPermissionState.NotDetermined
                }
                dispatch_async(dispatch_get_main_queue()) {
                    if (cont.isActive) cont.resume(state)
                }
            }
        }

    actual suspend fun requestPermission(): NotificationPermissionState =
        suspendCancellableCoroutine { cont ->
            val options = UNAuthorizationOptionAlert or UNAuthorizationOptionSound or UNAuthorizationOptionBadge
            UNUserNotificationCenter.currentNotificationCenter()
                .requestAuthorizationWithOptions(options) { granted, _ ->
                    val result = if (granted) {
                        NotificationPermissionState.Granted
                    } else {
                        NotificationPermissionState.Denied
                    }
                    dispatch_async(dispatch_get_main_queue()) {
                        if (cont.isActive) cont.resume(result)
                    }
                }
        }

    @OptIn(ExperimentalForeignApi::class)
    actual fun openSystemSettings(): Boolean {
        val url = NSURL.URLWithString(UIApplicationOpenSettingsURLString) ?: return false
        dispatch_async(dispatch_get_main_queue()) {
            UIApplication.sharedApplication.openURL(
                url = url,
                options = emptyMap<Any?, Any>(),
                completionHandler = null,
            )
        }
        return true
    }

    actual fun show(payload: LocalNotificationPayload): Boolean {
        return runCatching {
            val content = UNMutableNotificationContent().apply {
                setTitle(payload.title)
                setBody(payload.body)
                setSound(UNNotificationSound.defaultSound())
                val info = buildMap<Any?, Any> {
                    put("category", payload.category.name)
                    payload.deepLinkUrl?.takeIf { it.isNotBlank() }?.let { put("deepLink", it) }
                }
                setUserInfo(info)
            }
            val trigger = UNTimeIntervalNotificationTrigger.triggerWithTimeInterval(1.0, repeats = false)
            val request = UNNotificationRequest.requestWithIdentifier(
                identifier = payload.id,
                content = content,
                trigger = trigger,
            )
            UNUserNotificationCenter.currentNotificationCenter()
                .addNotificationRequest(request, withCompletionHandler = null)
            true
        }.getOrDefault(false)
    }

    actual fun refreshBackgroundSchedule(settings: PersistedSettings) {
        if (settings.notificationsEnabled && settings.hasAnyNotificationCategoryEnabled() && !settings.offlineMode) {
            IosNotificationRefreshBridge.refresh()
        } else {
            IosNotificationRefreshBridge.cancel()
        }
    }

    actual fun cancelBackgroundSchedule() {
        IosNotificationRefreshBridge.cancel()
    }
}
