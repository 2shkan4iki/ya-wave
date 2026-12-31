package com.yawave.app.ai

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer

internal object JavaOnnxRuntime {
    private data class CachedSession(
        val modelPath: String,
        val session: OrtSession,
    )

    private val lock = Any()
    private val sessions = HashMap<String, CachedSession>()

    val isRuntimeSupported: Boolean by lazy {
        runCatching {
            OrtEnvironment.getEnvironment() != null
        }.getOrDefault(false)
    }

    fun loadSession(
        sessionId: String,
        modelPath: String,
        intraOpThreads: Int = 4,
    ): Boolean {
        val file = File(modelPath)
        if (!file.isFile) return false
        synchronized(lock) {
            val existing = sessions[sessionId]
            if (existing != null && existing.modelPath == file.absolutePath) {
                return true
            }
            if (existing != null) {
                runCatching { existing.session.close() }
                sessions.remove(sessionId)
            }
            val env = OrtEnvironment.getEnvironment()
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, intraOpThreads.coerceAtLeast(1))
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(threads)
                setInterOpNumThreads(1)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            return try {
                val created = env.createSession(file.absolutePath, opts)
                sessions[sessionId] = CachedSession(file.absolutePath, created)
                true
            } catch (_: Throwable) {
                false
            } finally {
                runCatching { opts.close() }
            }
        }
    }

    fun runSession(
        sessionId: String,
        inputs: Map<String, OnnxTensorData>,
        outputNames: List<String>,
    ): Map<String, OnnxTensorData>? {
        val session = synchronized(lock) { sessions[sessionId]?.session } ?: return null
        val env = OrtEnvironment.getEnvironment()
        val inputTensors = LinkedHashMap<String, OnnxTensor>(inputs.size)
        try {
            for ((name, tensorData) in inputs) {
                inputTensors[name] = createOnnxTensor(env, tensorData)
            }
            val requested = if (outputNames.isEmpty()) session.outputNames else outputNames.toSet()
            session.run(inputTensors, requested).use { result ->
                val out = LinkedHashMap<String, OnnxTensorData>(requested.size)
                val orderedNames = if (outputNames.isEmpty()) session.outputNames.toList() else outputNames
                for (outName in orderedNames) {
                    val opt = result.get(outName)
                    if (!opt.isPresent) continue
                    val tensor = opt.get() as? OnnxTensor ?: continue
                    out[outName] = extractTensorData(tensor)
                }
                return out
            }
        } catch (_: Throwable) {
            return null
        } finally {
            for (t in inputTensors.values) {
                runCatching { t.close() }
            }
        }
    }

    fun releaseSession(sessionId: String) {
        synchronized(lock) {
            sessions.remove(sessionId)?.let { cached ->
                runCatching { cached.session.close() }
            }
        }
    }

    fun releaseAllSessions() {
        synchronized(lock) {
            for (cached in sessions.values) {
                runCatching { cached.session.close() }
            }
            sessions.clear()
        }
    }

    private fun createOnnxTensor(env: OrtEnvironment, data: OnnxTensorData): OnnxTensor = when (data) {
        is OnnxTensorData.Float32 -> OnnxTensor.createTensor(
            env,
            FloatBuffer.wrap(data.data),
            data.shape,
        )
        is OnnxTensorData.Int64 -> OnnxTensor.createTensor(
            env,
            LongBuffer.wrap(data.data),
            data.shape,
        )
        is OnnxTensorData.Bool -> {
            if (data.shape.size == 1 && data.shape[0] == data.data.size.toLong()) {
                OnnxTensor.createTensor(env, data.data)
            } else {
                val bytes = java.nio.ByteBuffer.allocateDirect(data.data.size)
                for (b in data.data) bytes.put(if (b) 1.toByte() else 0.toByte())
                bytes.rewind()
                OnnxTensor.createTensor(env, bytes, data.shape, OnnxJavaType.BOOL)
            }
        }
    }

    private fun extractTensorData(tensor: OnnxTensor): OnnxTensorData {
        val shape = tensor.info.shape
        return when (tensor.info.type) {
            OnnxJavaType.FLOAT -> {
                val fb = tensor.floatBuffer
                fb.rewind()
                val arr = FloatArray(fb.remaining())
                fb.get(arr)
                OnnxTensorData.Float32(arr, shape)
            }
            OnnxJavaType.INT64 -> {
                val lb = tensor.longBuffer
                lb.rewind()
                val arr = LongArray(lb.remaining())
                lb.get(arr)
                OnnxTensorData.Int64(arr, shape)
            }
            OnnxJavaType.BOOL -> {
                val bb = tensor.byteBuffer
                bb.rewind()
                val arr = BooleanArray(bb.remaining())
                for (i in arr.indices) arr[i] = bb.get() != 0.toByte()
                OnnxTensorData.Bool(arr, shape)
            }
            else -> {
                val fb = tensor.floatBuffer
                fb.rewind()
                val arr = FloatArray(fb.remaining())
                fb.get(arr)
                OnnxTensorData.Float32(arr, shape)
            }
        }
    }
}
