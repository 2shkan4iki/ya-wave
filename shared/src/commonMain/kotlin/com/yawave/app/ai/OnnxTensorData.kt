package com.yawave.app.ai

/**
 * Strongly typed tensor payload exchanged with the unified [PlatformOnnxRuntime] (ONNX Runtime 1.32.0)
 * across Desktop JVM, Android, and iOS.
 */
sealed class OnnxTensorData {
    abstract val shape: LongArray

    class Float32(
        val data: FloatArray,
        override val shape: LongArray,
    ) : OnnxTensorData()

    class Int64(
        val data: LongArray,
        override val shape: LongArray,
    ) : OnnxTensorData()

    class Bool(
        val data: BooleanArray,
        override val shape: LongArray,
    ) : OnnxTensorData()
}

/**
 * Unified cross-platform ONNX Runtime 1.32.0 session manager shared by all YaWave AI features
 * (Lyrics Sync, Lyrics Translation, AI DJ Mix, and Karaoke Vocal Separation).
 */
expect object PlatformOnnxRuntime {
    val isRuntimeSupported: Boolean

    fun loadSession(
        sessionId: String,
        modelPath: String,
        intraOpThreads: Int = 4,
    ): Boolean

    fun runSession(
        sessionId: String,
        inputs: Map<String, OnnxTensorData>,
        outputNames: List<String>,
    ): Map<String, OnnxTensorData>?

    fun releaseSession(sessionId: String)

    fun releaseAllSessions()
}
