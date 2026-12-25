package com.yawave.app.offline

import com.yawave.app.auth.createTokenStorage
import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.auth.currentEpochSeconds
import com.yawave.app.network.OfflineTrackOwner
import com.yawave.app.ui.state.createAppSettingsStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

interface IosOfflineReserveBackgroundHandler {
    fun schedule(earliestBeginEpochSeconds: Double)
    fun cancel()
}

interface IosOfflineReserveCompletionHandler {
    fun completed(success: Boolean)
}

class IosOfflineReserveRun internal constructor(private val job: Job) {
    fun cancel() = job.cancel()
}

/** Native BGProcessing entry point; it owns no UI or authentication controller. */
object IosOfflineReserveBackgroundBridge {
    private const val RUN_TIMEOUT_MS = 5L * 60L * 1_000L
    private const val MINIMUM_DELAY_MS = 60_000L
    private const val PERIODIC_DELAY_MS = 6L * 60L * 60L * 1_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var handler: IosOfflineReserveBackgroundHandler? = null
    private var generation = 0L
    private var planningJob: Job? = null
    private var activeJob: Job? = null
    private var activeUid: String? = null

    fun register(handler: IosOfflineReserveBackgroundHandler?) {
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

    /** Called by the native launch handler on the main queue. */
    fun start(completion: IosOfflineReserveCompletionHandler): IosOfflineReserveRun {
        activeJob?.cancel()
        activeUid = null
        var success = false
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = withTimeout(RUN_TIMEOUT_MS) {
                    val plan = loadPlan() ?: return@withTimeout OfflineReserveRunResult(cancelled = true)
                    activeUid = plan.uid
                    runOfflineReserveBackgroundWork(expectedUid = plan.uid)
                }
                success = !result.cancelled && result.failed == 0
            } catch (_: CancellationException) {
                // Expiration, opt-out and logout keep the durable jobs for another run.
            } catch (_: Throwable) {
                // A native BGTask must always receive its completion, including storage errors.
            }
        }
        activeJob = job
        // The completion hook also runs when expiration cancels before the coroutine starts.
        job.invokeOnCompletion { cause ->
            if (activeJob === job) {
                activeJob = null
                activeUid = null
            }
            completion.completed(success && cause == null)
        }
        val run = IosOfflineReserveRun(job)
        job.start()
        return run
    }

    private fun refreshOnMain() {
        val requestedGeneration = ++generation
        planningJob?.cancel()
        planningJob = scope.launch {
            val plan = try {
                loadPlan()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            if (generation != requestedGeneration) return@launch
            if (plan == null || (activeUid != null && activeUid != plan.uid)) {
                activeJob?.cancel()
                handler?.cancel()
            }
            if (plan != null) handler?.schedule(plan.earliestBeginMs / 1_000.0)
        }
    }

    private data class Plan(val uid: String, val earliestBeginMs: Long)

    private suspend fun loadPlan(): Plan? {
        val tokens = createTokenStorage()
        val session = tokens.loadSession() ?: return null
        val uid = session.accountStatus?.account?.uid?.takeIf { it > 0L }?.toString() ?: return null
        if (session.accessToken.isBlank() ||
            !session.hasVerifiedTruthfulPlus ||
            session.expiresAtEpochSec?.let { it <= currentEpochSeconds() } == true ||
            createAppSettingsStorage().load().offlineMode) return null
        val snapshot = createOfflineWaveStore().load(uid)
        val settings = snapshot.settings
        if (!settings.autoWaveEnabled && !settings.autoLikesEnabled) return null
        // Loading durable state may suspend while another account signs in or changes policy.
        val latest = tokens.loadSession() ?: return null
        if (latest.accessToken != session.accessToken ||
            latest.accountStatus?.account?.uid?.toString() != uid ||
            !latest.hasVerifiedTruthfulPlus ||
            latest.expiresAtEpochSec?.let { it <= currentEpochSeconds() } == true ||
            createAppSettingsStorage().load().offlineMode) return null
        val nowMs = currentEpochMillis()
        val nextRetryMs = snapshot.downloadJobs.asSequence().filter {
            it.track != null && when (it.owner) {
                OfflineTrackOwner.AutoWave -> settings.autoWaveEnabled
                OfflineTrackOwner.AutoLikes -> settings.autoLikesEnabled
                OfflineTrackOwner.Manual -> false
            }
        }.minOfOrNull { it.retryAfterMs }
        val earliestAllowedMs = when {
            nextRetryMs != null -> maxOf(nextRetryMs, snapshot.apiCooldownUntilMs)
            snapshot.apiCooldownUntilMs > nowMs -> snapshot.apiCooldownUntilMs
            else -> null
        }
        val earliestBeginMs = earliestAllowedMs?.coerceAtLeast(nowMs + MINIMUM_DELAY_MS)
            ?: (nowMs + PERIODIC_DELAY_MS)
        return Plan(uid, earliestBeginMs)
    }
}

actual fun refreshOfflineReserveBackgroundWork() = IosOfflineReserveBackgroundBridge.refresh()

actual fun cancelOfflineReserveBackgroundWork() = IosOfflineReserveBackgroundBridge.cancel()
