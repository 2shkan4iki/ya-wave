@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.yawave.app.ai

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.create
import platform.posix.memcpy

actual object PlatformOnnxRuntime {
    actual val isRuntimeSupported: Boolean
        get() = IosOnnxRuntimeBridge.currentHandler()?.isRuntimeSupported == true

    actual fun loadSession(sessionId: String, modelPath: String, intraOpThreads: Int): Boolean {
        val handler = IosOnnxRuntimeBridge.currentHandler() ?: return false
        return autoreleasepool {
            handler.loadSession(sessionId, modelPath, intraOpThreads)
        }
    }

    actual fun runSession(
        sessionId: String,
        inputs: Map<String, OnnxTensorData>,
        outputNames: List<String>,
    ): Map<String, OnnxTensorData>? {
        val handler = IosOnnxRuntimeBridge.currentHandler() ?: return null
        return autoreleasepool {
            val iosInputs = inputs.map { (name, tensor) ->
                when (tensor) {
                    is OnnxTensorData.Float32 -> IosOnnxTensor(
                        name = name,
                        typeCode = 0,
                        shape = tensor.shape,
                        rawData = tensor.data.toNSData(),
                    )
                    is OnnxTensorData.Int64 -> IosOnnxTensor(
                        name = name,
                        typeCode = 1,
                        shape = tensor.shape,
                        rawData = tensor.data.toNSData(),
                    )
                    is OnnxTensorData.Bool -> IosOnnxTensor(
                        name = name,
                        typeCode = 2,
                        shape = tensor.shape,
                        rawData = tensor.data.toNSData(),
                    )
                }
            }
            val iosOutputs = handler.runSession(sessionId, iosInputs, outputNames) ?: return@autoreleasepool null
            val result = LinkedHashMap<String, OnnxTensorData>(iosOutputs.size)
            for (o in iosOutputs) {
                when (o.typeCode) {
                    0 -> result[o.name] = OnnxTensorData.Float32(o.rawData.toFloatArray(), o.shape)
                    1 -> result[o.name] = OnnxTensorData.Int64(o.rawData.toLongArray(), o.shape)
                    2 -> result[o.name] = OnnxTensorData.Bool(o.rawData.toBooleanArray(), o.shape)
                }
            }
            result
        }
    }

    actual fun releaseSession(sessionId: String) {
        autoreleasepool {
            IosOnnxRuntimeBridge.currentHandler()?.releaseSession(sessionId)
        }
    }

    actual fun releaseAllSessions() {
        autoreleasepool {
            IosOnnxRuntimeBridge.currentHandler()?.releaseAllSessions()
        }
    }

    private fun FloatArray.toNSData(): NSData {
        if (isEmpty()) return NSData()
        return usePinned { pinned ->
            NSData.create(
                bytes = pinned.addressOf(0),
                length = (size.toLong() * 4L).toULong(),
            )
        }
    }

    private fun LongArray.toNSData(): NSData {
        if (isEmpty()) return NSData()
        return usePinned { pinned ->
            NSData.create(
                bytes = pinned.addressOf(0),
                length = (size.toLong() * 8L).toULong(),
            )
        }
    }

    private fun BooleanArray.toNSData(): NSData {
        if (isEmpty()) return NSData()
        val packed = ByteArray(size) { if (this[it]) 1 else 0 }
        return packed.usePinned { pinned ->
            NSData.create(
                bytes = pinned.addressOf(0),
                length = packed.size.toULong(),
            )
        }
    }

    private fun NSData.toFloatArray(): FloatArray {
        val count = (length.toLong() / 4L).toInt()
        if (count <= 0) return FloatArray(0)
        val src = bytes ?: return FloatArray(0)
        val out = FloatArray(count)
        out.usePinned { pinned ->
            memcpy(pinned.addressOf(0), src, (count.toLong() * 4L).toULong())
        }
        return out
    }

    private fun NSData.toLongArray(): LongArray {
        val count = (length.toLong() / 8L).toInt()
        if (count <= 0) return LongArray(0)
        val src = bytes ?: return LongArray(0)
        val out = LongArray(count)
        out.usePinned { pinned ->
            memcpy(pinned.addressOf(0), src, (count.toLong() * 8L).toULong())
        }
        return out
    }

    private fun NSData.toBooleanArray(): BooleanArray {
        val count = length.toInt()
        if (count <= 0) return BooleanArray(0)
        val src = bytes ?: return BooleanArray(0)
        val raw = ByteArray(count)
        raw.usePinned { pinned ->
            memcpy(pinned.addressOf(0), src, count.toULong())
        }
        return BooleanArray(count) { raw[it].toInt() != 0 }
    }
}
