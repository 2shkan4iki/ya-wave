package com.yawave.app.ui.shell

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toLong
import kotlinx.cinterop.value
import platform.Foundation.NSProcessInfo
import platform.Metal.MTLCreateSystemDefaultDevice
import platform.Metal.MTLDeviceProtocol
import platform.darwin.KERN_SUCCESS
import platform.darwin.MACH_TASK_BASIC_INFO
import platform.darwin.TASK_VM_INFO
import platform.darwin.THREAD_BASIC_INFO
import platform.darwin.TH_FLAGS_IDLE
import platform.darwin.TH_USAGE_SCALE
import platform.darwin.integer_tVar
import platform.darwin.mach_msg_type_number_tVar
import platform.darwin.mach_port_deallocate
import platform.darwin.mach_task_basic_info_data_t
import platform.darwin.mach_task_self_
import platform.darwin.task_info
import platform.darwin.task_threads
import platform.darwin.task_vm_info_data_t
import platform.darwin.thread_act_array_tVar
import platform.darwin.thread_act_tVar
import platform.darwin.thread_basic_info_data_t
import platform.darwin.thread_info
import platform.darwin.vm_deallocate
import kotlin.math.roundToInt

@OptIn(ExperimentalForeignApi::class)
actual object PlatformPerfMetrics {
    private val metalDevice: MTLDeviceProtocol? by lazy {
        runCatching { MTLCreateSystemDefaultDevice() }.getOrNull()
    }

    actual fun sample(): PerfMetricsSnapshot {
        return PerfMetricsSnapshot(
            cpuPercent = sampleCpuPercent(),
            gpuLabel = sampleGpuLabel(),
            ramUsedMb = sampleRamMb(),
        )
    }

    private fun sampleCpuPercent(): Int? = runCatching {
        memScoped {
            val threadsPtr = alloc<thread_act_array_tVar>()
            val threadCount = alloc<mach_msg_type_number_tVar>()
            val kr = task_threads(mach_task_self_, threadsPtr.ptr, threadCount.ptr)
            if (kr != KERN_SUCCESS) return@runCatching null
            val list = threadsPtr.value ?: return@runCatching null
            val count = threadCount.value.toInt()
            try {
                var totalUsage = 0.0
                val info = alloc<thread_basic_info_data_t>()
                val infoCount = alloc<mach_msg_type_number_tVar>()
                val baseCount = (sizeOf<thread_basic_info_data_t>() / sizeOf<integer_tVar>()).toUInt()
                for (i in 0 until count) {
                    infoCount.value = baseCount
                    val thrKr = thread_info(
                        list[i],
                        THREAD_BASIC_INFO.toUInt(),
                        info.ptr.reinterpret(),
                        infoCount.ptr,
                    )
                    if (thrKr == KERN_SUCCESS && (info.flags and TH_FLAGS_IDLE) == 0) {
                        totalUsage += info.cpu_usage.toDouble()
                    }
                }
                val cores = NSProcessInfo.processInfo.processorCount.toDouble().coerceAtLeast(1.0)
                ((totalUsage / TH_USAGE_SCALE.toDouble()) * 100.0 / cores)
                    .roundToInt()
                    .coerceIn(0, 100)
            } finally {
                for (i in 0 until count) {
                    mach_port_deallocate(mach_task_self_, list[i])
                }
                vm_deallocate(
                    mach_task_self_,
                    list.toLong().toULong(),
                    count.toULong() * sizeOf<thread_act_tVar>().toULong(),
                )
            }
        }
    }.getOrNull()

    private fun sampleRamMb(): Int? = runCatching {
        memScoped {
            val vmInfo = alloc<task_vm_info_data_t>()
            val count = alloc<mach_msg_type_number_tVar>()
            count.value = (sizeOf<task_vm_info_data_t>() / sizeOf<integer_tVar>()).toUInt()
            val vmKr = task_info(
                mach_task_self_,
                TASK_VM_INFO.toUInt(),
                vmInfo.ptr.reinterpret(),
                count.ptr,
            )
            if (vmKr == KERN_SUCCESS && vmInfo.phys_footprint > 0UL) {
                return@runCatching (vmInfo.phys_footprint / (1024UL * 1024UL)).toInt()
            }

            val basicInfo = alloc<mach_task_basic_info_data_t>()
            count.value = (sizeOf<mach_task_basic_info_data_t>() / sizeOf<integer_tVar>()).toUInt()
            val basicKr = task_info(
                mach_task_self_,
                MACH_TASK_BASIC_INFO.toUInt(),
                basicInfo.ptr.reinterpret(),
                count.ptr,
            )
            if (basicKr == KERN_SUCCESS && basicInfo.resident_size > 0UL) {
                (basicInfo.resident_size / (1024UL * 1024UL)).toInt()
            } else {
                null
            }
        }
    }.getOrNull()

    private fun sampleGpuLabel(): String? = runCatching {
        val bytes = metalDevice?.currentAllocatedSize ?: 0UL
        if (bytes > 0UL) "${(bytes / (1024UL * 1024UL)).toInt()}M" else null
    }.getOrNull()
}
