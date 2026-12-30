package com.yawave.app.lyrics

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

actual object PlatformTinyAsrEngine {
    actual val isRuntimeSupported: Boolean
        get() = IosTinyAsrBridge.currentHandler()?.isRuntimeSupported == true

    actual suspend fun transcribeChunk(
        modelDirPath: String,
        features: FloatArray,
        numFrames: Int,
        langId: Int,
        vocabMask: BooleanArray,
        blankIdx: Int,
        eouIdx: Int,
        contextSize: Int,
        maxTokensPerStep: Int,
    ): List<TimedTokenId> {
        val handler = IosTinyAsrBridge.currentHandler() ?: return emptyList()
        if (!handler.isRuntimeSupported) return emptyList()
        return withContext(Dispatchers.IO) {
            val packed = handler.transcribeChunkPacked(
                modelDirPath = modelDirPath,
                features = features,
                numFrames = numFrames,
                langId = langId,
                vocabMask = vocabMask,
                blankIdx = blankIdx,
                eouIdx = eouIdx,
                contextSize = contextSize,
                maxTokensPerStep = maxTokensPerStep,
            )
            val count = packed.size / 3
            val out = ArrayList<TimedTokenId>(count)
            for (i in 0 until count) {
                val base = i * 3
                out.add(
                    TimedTokenId(
                        tokenId = packed[base],
                        startFrame = packed[base + 1],
                        endFrame = packed[base + 2],
                    )
                )
            }
            out
        }
    }

    actual fun releaseSessions() {
        IosTinyAsrBridge.currentHandler()?.releaseSessions()
    }
}
