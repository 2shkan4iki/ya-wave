package com.yawave.app.ui.shell

import android.os.Debug
import android.os.Process
import android.os.SystemClock
import java.io.File
import kotlin.math.roundToInt

actual object PlatformPerfMetrics {
    private var lastCpuMs: Long = -1L
    private var lastWallMs: Long = -1L

    actual fun sample(): PerfMetricsSnapshot {
        val cpuPercent = sampleCpuPercent()
        val memInfo = runCatching { Debug.MemoryInfo().also { Debug.getMemoryInfo(it) } }.getOrNull()
        val ramUsedMb = sampleRamMb(memInfo)
        val gpuLabel = sampleGpuLabel(memInfo)
        return PerfMetricsSnapshot(
            cpuPercent = cpuPercent,
            gpuLabel = gpuLabel,
            ramUsedMb = ramUsedMb,
        )
    }

    @Synchronized
    private fun sampleCpuPercent(): Int? = runCatching {
        val nowCpuMs = Process.getElapsedCpuTime()
        val nowWallMs = SystemClock.elapsedRealtime()
        val prevCpuMs = lastCpuMs
        val prevWallMs = lastWallMs
        lastCpuMs = nowCpuMs
        lastWallMs = nowWallMs
        if (prevCpuMs < 0L || prevWallMs < 0L) return@runCatching null
        val deltaCpu = (nowCpuMs - prevCpuMs).coerceAtLeast(0L)
        val deltaWall = nowWallMs - prevWallMs
        if (deltaWall <= 0L) return@runCatching null
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        ((deltaCpu * 100.0) / (deltaWall * cores)).roundToInt().coerceIn(0, 100)
    }.getOrNull()

    private fun sampleRamMb(memInfo: Debug.MemoryInfo?): Int? {
        val totalPssKb = runCatching { memInfo?.totalPss ?: 0 }.getOrDefault(0)
        if (totalPssKb > 0) {
            return totalPssKb / 1024
        }
        return runCatching {
            val runtime = Runtime.getRuntime()
            val jvmUsedBytes = (runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0L)
            val nativeUsedBytes = Debug.getNativeHeapAllocatedSize().coerceAtLeast(0L)
            ((jvmUsedBytes + nativeUsedBytes) / (1024L * 1024L)).toInt()
        }.getOrNull()
    }

    private fun sampleGpuLabel(memInfo: Debug.MemoryInfo?): String? {
        val busyPercent = runCatching {
            val file = File("/sys/class/kgsl/kgsl-3d0/gpubusy")
            if (!file.canRead()) return@runCatching null
            val parts = file.readText().trim().split(Regex("\\s+"))
            if (parts.size < 2) return@runCatching null
            val busy = parts[0].toLongOrNull() ?: return@runCatching null
            val total = parts[1].toLongOrNull() ?: return@runCatching null
            if (total <= 0L) return@runCatching null
            ((busy * 100L) / total).toInt().coerceIn(0, 100)
        }.getOrNull()
        if (busyPercent != null) {
            return "${busyPercent}%"
        }
        val graphicsKb = runCatching {
            memInfo?.getMemoryStat("summary.graphics")?.toLongOrNull()
        }.getOrNull()
        return if (graphicsKb != null && graphicsKb > 0L) {
            "${graphicsKb / 1024L}M"
        } else {
            null
        }
    }
}
