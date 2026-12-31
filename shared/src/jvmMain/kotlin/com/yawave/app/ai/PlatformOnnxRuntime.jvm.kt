package com.yawave.app.ai

actual object PlatformOnnxRuntime {
    actual val isRuntimeSupported: Boolean
        get() = JavaOnnxRuntime.isRuntimeSupported

    actual fun loadSession(sessionId: String, modelPath: String, intraOpThreads: Int): Boolean =
        JavaOnnxRuntime.loadSession(sessionId, modelPath, intraOpThreads)

    actual fun runSession(
        sessionId: String,
        inputs: Map<String, OnnxTensorData>,
        outputNames: List<String>,
    ): Map<String, OnnxTensorData>? =
        JavaOnnxRuntime.runSession(sessionId, inputs, outputNames)

    actual fun releaseSession(sessionId: String) =
        JavaOnnxRuntime.releaseSession(sessionId)

    actual fun releaseAllSessions() =
        JavaOnnxRuntime.releaseAllSessions()
}
