package com.yawave.app.ai

import com.yawave.app.lyrics.PlatformTinyAsrEngine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Serializes all heavy on-device ONNX / TinyASR inference pipelines (Karaoke stem separation,
 * AI DJ track analysis, Lyrics auto-sync) so multiple sets of neural models are never loaded
 * in RAM simultaneously.
 */
object AiInferenceCoordinator {
    private val mutex = Mutex()

    val isBusy: Boolean
        get() = mutex.isLocked

    suspend fun <T> withInferenceLock(block: suspend () -> T): T = mutex.withLock { block() }

    fun tryReleaseIdleSessions() {
        if (!mutex.tryLock()) return
        try {
            runCatching { PlatformOnnxRuntime.releaseAllSessions() }
            runCatching { PlatformTinyAsrEngine.releaseSessions() }
        } finally {
            mutex.unlock()
        }
    }
}
