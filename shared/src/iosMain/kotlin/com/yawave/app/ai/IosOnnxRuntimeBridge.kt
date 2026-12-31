package com.yawave.app.ai

import kotlin.concurrent.Volatile
import platform.Foundation.NSData

/**
 * Flat ObjC/Swift-friendly tensor container used across the Kotlin/Native ↔ Swift/ObjC++ boundary.
 * [typeCode]: 0 = Float32, 1 = Int64, 2 = Bool (1 byte per element).
 */
data class IosOnnxTensor(
    val name: String,
    val typeCode: Int,
    val shape: LongArray,
    val rawData: NSData,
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
