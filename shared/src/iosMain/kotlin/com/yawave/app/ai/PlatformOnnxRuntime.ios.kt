package com.yawave.app.ai

actual object PlatformOnnxRuntime {
    actual val isRuntimeSupported: Boolean
        get() = IosOnnxRuntimeBridge.currentHandler()?.isRuntimeSupported == true

    actual fun loadSession(sessionId: String, modelPath: String, intraOpThreads: Int): Boolean {
        val handler = IosOnnxRuntimeBridge.currentHandler() ?: return false
        return handler.loadSession(sessionId, modelPath, intraOpThreads)
    }

    actual fun runSession(
        sessionId: String,
        inputs: Map<String, OnnxTensorData>,
        outputNames: List<String>,
    ): Map<String, OnnxTensorData>? {
        val handler = IosOnnxRuntimeBridge.currentHandler() ?: return null
        val iosInputs = inputs.map { (name, tensor) ->
            when (tensor) {
                is OnnxTensorData.Float32 -> IosOnnxTensor(
                    name = name,
                    typeCode = 0,
                    shape = tensor.shape,
                    floatData = tensor.data,
                )
                is OnnxTensorData.Int64 -> IosOnnxTensor(
                    name = name,
                    typeCode = 1,
                    shape = tensor.shape,
                    int64Data = tensor.data,
                )
                is OnnxTensorData.Bool -> IosOnnxTensor(
                    name = name,
                    typeCode = 2,
                    shape = tensor.shape,
                    boolData = tensor.data,
                )
            }
        }
        val iosOutputs = handler.runSession(sessionId, iosInputs, outputNames) ?: return null
        val result = LinkedHashMap<String, OnnxTensorData>(iosOutputs.size)
        for (o in iosOutputs) {
            when (o.typeCode) {
                0 -> result[o.name] = OnnxTensorData.Float32(o.floatData ?: FloatArray(0), o.shape)
                1 -> result[o.name] = OnnxTensorData.Int64(o.int64Data ?: LongArray(0), o.shape)
                2 -> result[o.name] = OnnxTensorData.Bool(o.boolData ?: BooleanArray(0), o.shape)
            }
        }
        return result
    }

    actual fun releaseSession(sessionId: String) {
        IosOnnxRuntimeBridge.currentHandler()?.releaseSession(sessionId)
    }

    actual fun releaseAllSessions() {
        IosOnnxRuntimeBridge.currentHandler()?.releaseAllSessions()
    }
}
