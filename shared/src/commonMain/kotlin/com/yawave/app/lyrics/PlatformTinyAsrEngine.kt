package com.yawave.app.lyrics

data class TimedTokenId(
    val tokenId: Int,
    val startFrame: Int,
    val endFrame: Int,
)

/**
 * Platform-backed ONNX Runtime runner for TinyASR (`en-ru-uk`, INT8).
 * Runs encoder + greedy TDT decoder/joiner inside the platform runtime so
 * there is zero per-frame JNI/Swift bridge overhead.
 */
expect object PlatformTinyAsrEngine {
    val isRuntimeSupported: Boolean

    suspend fun transcribeChunk(
        modelDirPath: String,
        features: FloatArray,
        numFrames: Int,
        langId: Int,
        vocabMask: BooleanArray,
        blankIdx: Int,
        eouIdx: Int,
        contextSize: Int,
        maxTokensPerStep: Int,
    ): List<TimedTokenId>

    fun releaseSessions()
}
