package com.yawave.app.ui.shell

data class PerfMetricsSnapshot(
    val cpuPercent: Int? = null,
    val gpuLabel: String? = null,
    val ramUsedMb: Int? = null,
)

expect object PlatformPerfMetrics {
    fun sample(): PerfMetricsSnapshot
}
