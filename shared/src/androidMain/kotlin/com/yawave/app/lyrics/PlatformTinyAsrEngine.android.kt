package com.yawave.app.lyrics

actual object PlatformTinyAsrEngine {
    actual val isRuntimeSupported: Boolean
        get() = JavaTinyAsrEngine.isRuntimeSupported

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
    ): List<TimedTokenId> = JavaTinyAsrEngine.transcribeChunk(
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

    actual fun releaseSessions() = JavaTinyAsrEngine.releaseSessions()
}
