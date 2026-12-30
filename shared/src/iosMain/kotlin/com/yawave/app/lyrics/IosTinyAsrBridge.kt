package com.yawave.app.lyrics

import kotlin.concurrent.Volatile

/**
 * Bridge implemented by the iOS app target (`IosTinyAsrBridgeAdapter.swift` + `YWOnnxTinyAsr.mm`)
 * to run TinyASR ONNX inference via the native iOS ONNX Runtime XCFramework.
 */
interface IosTinyAsrHandler {
    val isRuntimeSupported: Boolean

    /**
     * Runs encoder + greedy TDT decoding on one audio chunk and returns a packed IntArray
     * of `[tokenId0, startFrame0, endFrame0, tokenId1, startFrame1, endFrame1, ...]`.
     */
    fun transcribeChunkPacked(
        modelDirPath: String,
        features: FloatArray,
        numFrames: Int,
        langId: Int,
        vocabMask: BooleanArray,
        blankIdx: Int,
        eouIdx: Int,
        contextSize: Int,
        maxTokensPerStep: Int,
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
