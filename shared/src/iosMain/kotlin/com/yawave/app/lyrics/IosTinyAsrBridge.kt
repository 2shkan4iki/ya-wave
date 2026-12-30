package com.yawave.app.lyrics

import kotlin.concurrent.Volatile

data class IosEncodedChunk(
    val data: FloatArray,
    val numFrames: Int,
    val dim: Int,
)

/**
 * Bridge implemented by the iOS app target (`IosTinyAsrBridgeAdapter.swift` + `YWOnnxTinyAsr.mm`)
 * to run TinyASR ONNX inference via the native iOS ONNX Runtime XCFramework.
 */
interface IosTinyAsrHandler {
    val isRuntimeSupported: Boolean

    fun encodeChunk(
        modelDirPath: String,
        features: FloatArray,
        numFrames: Int,
        langId: Int,
    ): IosEncodedChunk?

    /**
     * Runs continuous greedy TDT decoding on concatenated encoder frames and returns a packed
     * IntArray of `[tokenId0, startFrame0, endFrame0, ...]`.
     */
    fun decodeContinuousPacked(
        modelDirPath: String,
        encoderOutFlat: FloatArray,
        totalFrames: Int,
        encDim: Int,
        vocabMask: BooleanArray,
        blankIdx: Int,
        eouIdx: Int,
        contextSize: Int,
        maxTokensPerStep: Int,
        blankBias: Float,
    ): IntArray

    fun releaseSessions()
}

object IosTinyAsrBridge {
    @Volatile
    private var handler: IosTinyAsrHandler? = null

    fun register(handler: IosTinyAsrHandler) {
        this.handler = handler
        LyricsModelManager.refreshState()
    }

    internal fun currentHandler(): IosTinyAsrHandler? = handler
}
