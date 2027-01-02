package com.yawave.app.ui.shell

import com.sun.management.OperatingSystemMXBean
import java.io.File
import java.lang.management.ManagementFactory
import kotlin.math.roundToInt

actual object PlatformPerfMetrics {
    private val drmCardRegex = Regex("^card\\d+$")
    private val whitespaceRegex = Regex("\\s+")

    actual fun sample(): PerfMetricsSnapshot {
        return PerfMetricsSnapshot(
            cpuPercent = sampleCpuPercent(),
            gpuLabel = sampleGpuLabel(),
            ramUsedMb = sampleRamMb(),
        )
    }

    private fun sampleCpuPercent(): Int? = runCatching {
        val osBean = ManagementFactory.getOperatingSystemMXBean() as? OperatingSystemMXBean
            ?: return@runCatching null
        val load = osBean.processCpuLoad
        if (load >= 0.0 && !load.isNaN()) {
            (load * 100.0).roundToInt().coerceIn(0, 100)
        } else {
            null
        }
    }.getOrNull()

    private fun sampleRamMb(): Int? {
        val procRssMb = runCatching {
            val statusFile = File("/proc/self/status")
            if (!statusFile.canRead()) return@runCatching null
            val rssKb = statusFile.useLines { lines ->
                lines.firstOrNull { it.startsWith("VmRSS:") }
                    ?.removePrefix("VmRSS:")
                    ?.trim()
                    ?.split(whitespaceRegex)
                    ?.firstOrNull()
                    ?.toLongOrNull()
            }
            if (rssKb != null && rssKb > 0L) (rssKb / 1024L).toInt() else null
        }.getOrNull()
        if (procRssMb != null) {
            return procRssMb
        }
        return runCatching {
            val memBean = ManagementFactory.getMemoryMXBean()
            val heapBytes = memBean.heapMemoryUsage.used.coerceAtLeast(0L)
            val nonHeapBytes = memBean.nonHeapMemoryUsage.used.coerceAtLeast(0L)
            ((heapBytes + nonHeapBytes) / (1024L * 1024L)).toInt()
        }.getOrNull()
    }

    private fun sampleGpuLabel(): String? = runCatching {
        val drmDir = File("/sys/class/drm")
        if (!drmDir.isDirectory) return@runCatching null
        val cards = drmDir.listFiles()
            ?.filter { drmCardRegex.matches(it.name) }
            ?.sortedBy { it.name }
            ?: return@runCatching null
        for (card in cards) {
            val busyFile = File(card, "device/gpu_busy_percent")
            if (!busyFile.canRead()) continue
            val pct = runCatching { busyFile.readText().trim().toIntOrNull() }.getOrNull()
            if (pct != null) {
                return@runCatching "${pct.coerceIn(0, 100)}%"
            }
        }
        null
    }.getOrNull()
}
