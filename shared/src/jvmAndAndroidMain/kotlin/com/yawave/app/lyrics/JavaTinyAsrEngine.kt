package com.yawave.app.lyrics

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.yawave.app.ai.trimPlatformNativeHeap
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

internal object JavaTinyAsrEngine {
    private class ManagedSessionBundle(
        val modelDirPath: String,
        val env: OrtEnvironment,
        val encoder: OrtSession,
        val decoder: OrtSession,
        val joiner: OrtSession,
    ) {
        private val stateLock = Any()
        private var activeRuns: Int = 0
        private var closed: Boolean = false

        fun tryAcquire(): Boolean = synchronized(stateLock) {
            if (closed) return false
            activeRuns++
            true
        }

        fun release() {
            val shouldClose = synchronized(stateLock) {
                activeRuns--
                closed && activeRuns == 0
            }
            if (shouldClose) {
                closeSessions()
            }
        }

        fun markClosed() {
            val shouldClose = synchronized(stateLock) {
                if (closed) return
                closed = true
                activeRuns == 0
            }
            if (shouldClose) {
                closeSessions()
            }
        }

        private fun closeSessions() {
            runCatching { encoder.close() }
            runCatching { decoder.close() }
            runCatching { joiner.close() }
            trimPlatformNativeHeap()
        }
    }

    private val lock = Any()
    private var currentBundle: ManagedSessionBundle? = null

    val isRuntimeSupported: Boolean by lazy {
        runCatching {
            OrtEnvironment.getEnvironment() != null
        }.getOrDefault(false)
    }

    private fun acquireBundle(modelDirPath: String): ManagedSessionBundle? {
        var oldBundle: ManagedSessionBundle? = null
        return try {
            synchronized(lock) {
                val existing = currentBundle
                if (existing != null && existing.modelDirPath == modelDirPath && existing.tryAcquire()) {
                    return existing
                }
                if (existing != null) {
                    oldBundle = existing
                    currentBundle = null
                }

                val encFile = File(modelDirPath, "encoder.int8.onnx")
                val decFile = File(modelDirPath, "decoder.int8.onnx")
                val joinFile = File(modelDirPath, "joiner.int8.onnx")
                if (!encFile.isFile || !decFile.isFile || !joinFile.isFile) {
                    null
                } else {
                    val ortEnv = OrtEnvironment.getEnvironment()
                    val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 2)
                    val opts = OrtSession.SessionOptions().apply {
                        setIntraOpNumThreads(threads)
                        setInterOpNumThreads(1)
                        setCPUArenaAllocator(false)
                        setMemoryPatternOptimization(false)
                        runCatching { addConfigEntry("session.intra_op.allow_spinning", "0") }
                        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    }
                    var enc: OrtSession? = null
                    var dec: OrtSession? = null
                    var join: OrtSession? = null
                    try {
                        enc = ortEnv.createSession(encFile.absolutePath, opts)
                        dec = ortEnv.createSession(decFile.absolutePath, opts)
                        join = ortEnv.createSession(joinFile.absolutePath, opts)
                        val created = ManagedSessionBundle(modelDirPath, ortEnv, enc, dec, join)
                        created.tryAcquire()
                        currentBundle = created
                        created
                    } catch (t: Throwable) {
                        runCatching { join?.close() }
                        runCatching { dec?.close() }
                        runCatching { enc?.close() }
                        throw t
                    } finally {
                        runCatching { opts.close() }
                    }
                }
            }
        } finally {
            oldBundle?.markClosed()
        }
    }

    fun releaseSessions() {
        val old = synchronized(lock) {
            val prev = currentBundle
            currentBundle = null
            prev
        }
        old?.markClosed()
    }

    suspend fun encodeChunk(
        modelDirPath: String,
        features: FloatArray,
        numFrames: Int,
        langId: Int,
    ): EncodedAudioChunk? = withContext(Dispatchers.IO) {
        if (numFrames <= 0 || features.size < numFrames * KaldiFbankExtractor.NUM_MEL_BINS) {
            return@withContext null
        }
        val bundle = acquireBundle(modelDirPath) ?: return@withContext null
        try {
            val encSession = bundle.encoder
            val ortEnv = bundle.env

            val featTensor = OnnxTensor.createTensor(
                ortEnv,
                FloatBuffer.wrap(features, 0, numFrames * KaldiFbankExtractor.NUM_MEL_BINS),
                longArrayOf(1L, numFrames.toLong(), KaldiFbankExtractor.NUM_MEL_BINS.toLong()),
            )
            val lensTensor = OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(longArrayOf(numFrames.toLong())), longArrayOf(1L))
            val langTensor = OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(longArrayOf(langId.toLong())), longArrayOf(1L))

            try {
                encSession.run(
                    mapOf(
                        "features" to featTensor,
                        "features_lens" to lensTensor,
                        "language_id" to langTensor,
                    ),
                ).use { encRes ->
                    val outTensor = encRes.get("encoder_out").get() as OnnxTensor
                    val lenTensor = encRes.get("encoder_out_lens").get() as OnnxTensor
                    val shape = outTensor.info.shape
                    val totalT = shape[1].toInt()
                    val encDim = shape[2].toInt()
                    val rawLen = lenTensor.longBuffer.get(0).toInt()
                    val encFrames = rawLen.coerceIn(0, totalT)
                    if (encFrames <= 0 || encDim <= 0) return@withContext null
                    val buf = outTensor.floatBuffer
                    val flat = FloatArray(encFrames * encDim)
                    buf.rewind()
                    buf.get(flat, 0, flat.size)
                    EncodedAudioChunk(data = flat, numFrames = encFrames, dim = encDim)
                }
            } finally {
                featTensor.close()
                lensTensor.close()
                langTensor.close()
            }
        } finally {
            bundle.release()
        }
    }

    suspend fun decodeContinuous(
        modelDirPath: String,
        encoderOutFlat: FloatArray,
        totalFrames: Int,
        encDim: Int,
        vocabMask: BooleanArray,
        blankIdx: Int,
        eouIdx: Int,
        contextSize: Int,
        maxTokensPerStep: Int,
        blankBias: Float = 0.0f,
    ): List<TimedTokenId> = withContext(Dispatchers.IO) {
        if (totalFrames <= 0 || encDim <= 0 || encoderOutFlat.size < totalFrames * encDim) {
            return@withContext emptyList()
        }
        val bundle = acquireBundle(modelDirPath) ?: return@withContext emptyList()
        try {
            val decSession = bundle.decoder
            val joinSession = bundle.joiner
            val ortEnv = bundle.env

            val hist = LongArray(contextSize) { blankIdx.toLong() }
            var curH = FloatArray(encDim)
            var curC = FloatArray(encDim)
            var curDecOut = FloatArray(encDim)

            fun runDecoder(tokensHist: LongArray, hIn: FloatArray, cIn: FloatArray): Triple<FloatArray, FloatArray, FloatArray> {
                val tTok = OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(tokensHist), longArrayOf(1L, contextSize.toLong()))
                val tH = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(hIn), longArrayOf(1L, 1L, encDim.toLong()))
                val tC = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(cIn), longArrayOf(1L, 1L, encDim.toLong()))
                try {
                    decSession.run(mapOf("tokens" to tTok, "h" to tH, "c" to tC)).use { res ->
                        val dOutT = res.get("decoder_out").get() as OnnxTensor
                        val hOutT = res.get("h_out").get() as OnnxTensor
                        val cOutT = res.get("c_out").get() as OnnxTensor
                        val dArr = FloatArray(encDim).also { dOutT.floatBuffer.apply { rewind(); get(it) } }
                        val hArr = FloatArray(encDim).also { hOutT.floatBuffer.apply { rewind(); get(it) } }
                        val cArr = FloatArray(encDim).also { cOutT.floatBuffer.apply { rewind(); get(it) } }
                        return Triple(dArr, hArr, cArr)
                    }
                } finally {
                    tTok.close()
                    tH.close()
                    tC.close()
                }
            }

            runDecoder(hist, curH, curC).let { (d, h, c) ->
                curDecOut = d
                curH = h
                curC = c
            }

            val emitted = ArrayList<TimedTokenId>(totalFrames / 4)
            val encFrameBuf = FloatArray(encDim)
            var t = 0
            var symOnStep = 0

            while (t < totalFrames) {
                if ((t and 31) == 0) coroutineContext.ensureActive()
                encoderOutFlat.copyInto(encFrameBuf, destinationOffset = 0, startIndex = t * encDim, endIndex = (t + 1) * encDim)

                var bestTok = blankIdx
                var bestStep = 1
                val tEnc = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(encFrameBuf), longArrayOf(1L, encDim.toLong()))
                val tDec = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(curDecOut), longArrayOf(1L, encDim.toLong()))
                try {
                    joinSession.run(mapOf("encoder_out" to tEnc, "decoder_out" to tDec)).use { res ->
                        val logitsT = res.get("logits").get() as OnnxTensor
                        val durT = res.get("durations").get() as OnnxTensor
                        val logitsBuf = logitsT.floatBuffer
                        val durBuf = durT.floatBuffer
                        val vocabSize = logitsBuf.remaining()
                        val numDurs = durBuf.remaining()

                        var maxLogit = Float.NEGATIVE_INFINITY
                        var argmaxTok = blankIdx
                        for (v in 0 until vocabSize) {
                            if (v < vocabMask.size && vocabMask[v]) continue
                            var lv = logitsBuf.get(v)
                            if (v == blankIdx && blankBias != 0.0f) {
                                lv -= blankBias
                            }
                            if (lv > maxLogit) {
                                maxLogit = lv
                                argmaxTok = v
                            }
                        }
                        bestTok = argmaxTok

                        val startDurIdx = if (bestTok == blankIdx) 1 else 0
                        var maxDur = Float.NEGATIVE_INFINITY
                        var argmaxDur = 1
                        for (d in startDurIdx until numDurs) {
                            val dv = durBuf.get(d)
                            if (dv > maxDur) {
                                maxDur = dv
                                argmaxDur = d
                            }
                        }
                        bestStep = argmaxDur
                    }
                } finally {
                    tEnc.close()
                    tDec.close()
                }

                if (bestTok != blankIdx) {
                    if (bestTok != eouIdx) {
                        val endFrame = t + bestStep.coerceAtLeast(1)
                        emitted.add(TimedTokenId(tokenId = bestTok, startFrame = t, endFrame = endFrame))
                    }
                    for (i in 0 until contextSize - 1) {
                        hist[i] = hist[i + 1]
                    }
                    hist[contextSize - 1] = bestTok.toLong()
                    runDecoder(hist, curH, curC).let { (d, h, c) ->
                        curDecOut = d
                        curH = h
                        curC = c
                    }
                    symOnStep++
                    if (bestStep == 0 && symOnStep >= maxTokensPerStep) {
                        bestStep = 1
                    }
                }
                if (bestStep > 0) {
                    t += bestStep
                    symOnStep = 0
                }
            }

            emitted
        } finally {
            bundle.release()
        }
    }
}
