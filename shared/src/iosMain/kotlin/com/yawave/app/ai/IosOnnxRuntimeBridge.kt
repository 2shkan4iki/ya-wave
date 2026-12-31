package com.yawave.app.ai

import kotlin.concurrent.Volatile

/**
 * Flat ObjC/Swift-friendly tensor container used across the Kotlin/Native ↔ Swift/ObjC++ boundary.
 * [typeCode]: 0 = Float32, 1 = Int64, 2 = Bool.
 */
data class IosOnnxTensor(
    val name: String,
    val typeCode: Int,
    val shape: LongArray,
    val floatData: FloatArray? = null,
    val int64Data: LongArray? = null,
    val boolData: BooleanArray? = null,
)

interface IosOnnxRuntimeHandler {
    val isRuntimeSupported: Boolean

    fun loadSession(
        sessionId: String,
        modelPath: String,
        intraOpThreads: Int,
    ): Boolean

    fun runSession(
        sessionId: String,
        inputs: List<IosOnnxTensor>,
        outputNames: List<String>,
    ): List<IosOnnxTensor>?

    fun releaseSession(sessionId: String)

    fun releaseAllSessions()
}

object IosOnnxRuntimeBridge {
    @Volatile
    private var handler: IosOnnxRuntimeHandler? = null

    fun register(handler: IosOnnxRuntimeHandler) {
        this.handler = handler
        AiModelManager.refreshAll()
    }

    internal fun currentHandler(): IosOnnxRuntimeHandler? = handler
}
