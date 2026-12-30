package com.yawave.app.lyrics

data class EncodedAudioChunk(
    val data: FloatArray,
    val numFrames: Int,
    val dim: Int,
)

data class TimedTokenId(
    val tokenId: Int,
    val startFrame: Int,
    val endFrame: Int,
)

/**
 * Platform-backed ONNX Runtime runner for TinyASR (`en-ru-uk`, INT8).
 * Encodes 30s audio chunks independently (allowing live progress & cancellation),
 * then runs a single continuous greedy TDT decode pass across the concatenated
 * encoder frames so the LSTM prediction state never resets mid-song.
 */
expect object PlatformTinyAsrEngine {
    val isRuntimeSupported: Boolean

    suspend fun encodeChunk(
        modelDirPath: String,
        features: FloatArray,
        numFrames: Int,
        langId: Int,
    ): EncodedAudioChunk?

    suspend fun decodeContinuous(
        modelDirPath: String,
        encoderOutFlat: FloatArray,
        totalFrames: Int,
        encDim: Int,
        vocabMask: BooleanArray,
        blankIdx: Int,
        eouIdx: Int,
        contextSize: Int,
        maxTokensPerStep: Int,
        blankBias: Float = 0.0f,
    ): List<TimedTokenId>

    fun releaseSessions()
}
