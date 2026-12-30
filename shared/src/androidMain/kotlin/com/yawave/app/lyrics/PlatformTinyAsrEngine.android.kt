package com.yawave.app.lyrics

actual object PlatformTinyAsrEngine {
    actual val isRuntimeSupported: Boolean
        get() = JavaTinyAsrEngine.isRuntimeSupported

    actual suspend fun encodeChunk(
        modelDirPath: String,
        features: FloatArray,
        numFrames: Int,
        langId: Int,
    ): EncodedAudioChunk? = JavaTinyAsrEngine.encodeChunk(
        modelDirPath = modelDirPath,
        features = features,
        numFrames = numFrames,
        langId = langId,
    )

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
    ): List<TimedTokenId> = JavaTinyAsrEngine.decodeContinuous(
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

    actual fun releaseSessions() = JavaTinyAsrEngine.releaseSessions()
}
