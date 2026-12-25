package com.yawave.app.offline

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import androidx.work.workDataOf
import com.yawave.app.auth.createTokenStorage
import com.yawave.app.auth.currentEpochSeconds
import com.yawave.app.network.OfflineTrackOwner
import com.yawave.app.ui.assets.PlatformAssetStorage
import com.yawave.app.ui.state.createAppSettingsStorage
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

object OfflineReserveBackgroundScheduler {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val generation = AtomicLong()
    private val constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.UNMETERED)
        .setRequiresBatteryNotLow(true)
        .build()

    fun refresh() {
        val requested = generation.incrementAndGet()
        scope.launch {
            try {
                mutex.withLock {
                    if (generation.get() != requested) return@withLock
                    val context = PlatformAssetStorage.contextOrNull() ?: return@withLock
                    val manager = WorkManager.getInstance(context)
                    val uid = currentBackgroundUid()
                    val snapshot = uid?.let { createOfflineWaveStore().load(it) }
                    val jobs = snapshot?.let(::pendingBackgroundJobs).orEmpty()
                    if (generation.get() != requested) return@withLock
                    if (uid == null || jobs.isEmpty()) {
                        manager.cancelAllWorkByTag(WORK_TAG).await()
                        return@withLock
                    }

                    val accountTag = accountTag(uid)
                    manager.getWorkInfosByTagFlow(WORK_TAG).first()
                        .filter { !it.state.isFinished && accountTag !in it.tags }
                        .forEach { manager.cancelWorkById(it.id).await() }
                    if (generation.get() != requested) return@withLock

                    // Periodic work survives process death as a fallback while this durable queue exists.
                    manager.enqueueUniquePeriodicWork(
                        periodicName(uid), ExistingPeriodicWorkPolicy.KEEP,
                        PeriodicWorkRequestBuilder<OfflineReserveWorker>(1L, TimeUnit.HOURS)
                            .setInitialDelay(1L, TimeUnit.HOURS)
                            .setInputData(workDataOf(KEY_UID to uid))
                            .setConstraints(constraints)
                            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
                            .addTag(WORK_TAG).addTag(accountTag).build(),
                    ).await()
                    if (generation.get() != requested) return@withLock

                    val now = System.currentTimeMillis()
                    val earliestAllowed = maxOf(jobs.minOf { it.retryAfterMs }, snapshot?.apiCooldownUntilMs ?: 0L)
                    val delay = (earliestAllowed - now).coerceAtLeast(0L)
                    val existing = manager.getWorkInfosForUniqueWorkFlow(immediateName(uid)).first()
                        .filterNot { it.state.isFinished }
                    val queued = existing.firstOrNull { it.state != WorkInfo.State.RUNNING }
                    if (queued != null && (existing.any { it.state == WorkInfo.State.RUNNING } ||
                            queued.nextScheduleTimeMillis <= now + delay)) return@withLock
                    if (generation.get() != requested) return@withLock

                    // One successor covers jobs added while a running worker is about to finish.
                    val policy = when {
                        queued != null -> ExistingWorkPolicy.REPLACE
                        existing.isNotEmpty() -> ExistingWorkPolicy.APPEND_OR_REPLACE
                        else -> ExistingWorkPolicy.KEEP
                    }
                    manager.enqueueUniqueWork(
                        immediateName(uid), policy,
                        OneTimeWorkRequestBuilder<OfflineReserveWorker>()
                            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                            .setInputData(workDataOf(KEY_UID to uid))
                            .setConstraints(constraints)
                            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
                            .addTag(WORK_TAG).addTag(accountTag).build(),
                    ).await()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(LOG_TAG, "Cannot schedule offline reserve background work", error)
            }
        }
    }

    fun cancel() {
        val requested = generation.incrementAndGet()
        scope.launch {
            try {
                mutex.withLock {
                    if (generation.get() != requested) return@withLock
                    val context = PlatformAssetStorage.contextOrNull() ?: return@withLock
                    WorkManager.getInstance(context).cancelAllWorkByTag(WORK_TAG).await()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(LOG_TAG, "Cannot cancel offline reserve background work", error)
            }
        }
    }

    /** Avoid cancelling this successful one-time worker while retiring its periodic fallback. */
    internal suspend fun retireCompletedQueue(uid: String) = mutex.withLock {
        if (currentBackgroundUid() == uid && pendingBackgroundJobs(uid).isNotEmpty()) return@withLock
        val context = PlatformAssetStorage.contextOrNull() ?: return@withLock
        WorkManager.getInstance(context).cancelUniqueWork(periodicName(uid)).await()
    }
}

/** WorkManager persists UID only; credentials and settings are read afresh for every invocation. */
class OfflineReserveWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        PlatformAssetStorage.init(applicationContext)
        val uid = inputData.getString(KEY_UID)?.takeIf { it.isNotBlank() } ?: return Result.success()
        try {
            if (currentBackgroundUid() != uid || pendingBackgroundJobs(uid).isEmpty()) {
                OfflineReserveBackgroundScheduler.retireCompletedQueue(uid)
                return Result.success()
            }
            val result = withTimeout(TimeUnit.MINUTES.toMillis(8L)) {
                runOfflineReserveBackgroundWork(expectedUid = uid)
            }
            if (result.blockedUntilMs != null) {
                OfflineReserveBackgroundScheduler.refresh()
                return Result.success()
            }
            OfflineReserveBackgroundScheduler.retireCompletedQueue(uid)
            return if (!result.cancelled && (result.failed > 0 || pendingBackgroundJobs(uid).isNotEmpty())) {
                Result.retry()
            } else {
                Result.success()
            }
        } catch (_: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            return Result.retry()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return Result.retry()
        }
    }
}

private fun currentBackgroundUid(): String? {
    if (createAppSettingsStorage().load().offlineMode) return null
    val session = createTokenStorage().loadSession() ?: return null
    if (session.accessToken.isBlank()) return null
    if (session.expiresAtEpochSec?.let { it <= currentEpochSeconds() } == true) return null
    if (!session.hasVerifiedTruthfulPlus) return null
    return session.accountStatus?.account?.uid?.takeIf { it > 0L }?.toString()
}

actual fun refreshOfflineReserveBackgroundWork() = OfflineReserveBackgroundScheduler.refresh()
actual fun cancelOfflineReserveBackgroundWork() = OfflineReserveBackgroundScheduler.cancel()

private suspend fun pendingBackgroundJobs(uid: String): List<OfflineWaveDownloadJob> =
    pendingBackgroundJobs(createOfflineWaveStore().load(uid))

private fun pendingBackgroundJobs(snapshot: OfflineWaveSnapshot): List<OfflineWaveDownloadJob> =
    snapshot.downloadJobs.filter { job ->
        job.track != null && when (job.owner) {
            OfflineTrackOwner.AutoWave -> snapshot.settings.autoWaveEnabled
            OfflineTrackOwner.AutoLikes -> snapshot.settings.autoLikesEnabled
            OfflineTrackOwner.Manual -> false
        }
    }

private fun accountTag(uid: String): String = "$WORK_TAG:${offlineWaveAccountKey(uid)}"
private fun periodicName(uid: String): String = "${accountTag(uid)}:periodic"
private fun immediateName(uid: String): String = "${accountTag(uid)}:pending"
private const val WORK_TAG = "offline-reserve"
private const val KEY_UID = "uid"
private const val LOG_TAG = "OfflineReserve"
