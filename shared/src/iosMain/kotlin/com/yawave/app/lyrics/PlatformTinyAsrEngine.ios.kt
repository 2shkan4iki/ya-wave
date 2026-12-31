package com.yawave.app.lyrics

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

actual object PlatformTinyAsrEngine {
    actual val isRuntimeSupported: Boolean
        get() = IosTinyAsrBridge.currentHandler()?.isRuntimeSupported == true

    actual suspend fun encodeChunk(
        modelDirPath: String,
        features: FloatArray,
        numFrames: Int,
        langId: Int,
    ): EncodedAudioChunk? {
        if (numFrames <= 0 || features.size.toLong() < numFrames.toLong() * KaldiFbankExtractor.NUM_MEL_BINS.toLong()) {
            return null
        }
        val handler = IosTinyAsrBridge.currentHandler() ?: return null
        if (!handler.isRuntimeSupported) return null
        return withContext(Dispatchers.IO) {
            handler.encodeChunk(
                modelDirPath = modelDirPath,
                features = features,
                numFrames = numFrames,
                langId = langId,
            )?.let { EncodedAudioChunk(it.data, it.numFrames, it.dim) }
        }
    }

    actual suspend fun decodeContinuous(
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
    ): List<TimedTokenId> {
        if (totalFrames <= 0 || encDim <= 0 || encoderOutFlat.size.toLong() < totalFrames.toLong() * encDim.toLong()) {
            return emptyList()
        }
        val handler = IosTinyAsrBridge.currentHandler() ?: return emptyList()
        if (!handler.isRuntimeSupported) return emptyList()
        return withContext(Dispatchers.IO) {
            val packed = handler.decodeContinuousPacked(
                modelDirPath = modelDirPath,
                encoderOutFlat = encoderOutFlat,
                totalFrames = totalFrames,
                encDim = encDim,
                vocabMask = vocabMask,
                blankIdx = blankIdx,
                eouIdx = eouIdx,
                contextSize = contextSize,
                maxTokensPerStep = maxTokensPerStep,
                blankBias = blankBias,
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
