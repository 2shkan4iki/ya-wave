package com.yawave.app.ai.karaoke

import com.yawave.app.ai.AiInferenceCoordinator
import com.yawave.app.ai.AiModelId
import com.yawave.app.ai.AiModelManager
import com.yawave.app.ai.OnnxTensorData
import com.yawave.app.ai.PlatformAiStorage
import com.yawave.app.ai.PlatformOnnxRuntime
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Pure-Kotlin on-device Spleeter 2-stems (`accompaniment.fp16.onnx` + `vocals.fp16.onnx`)
 * Karaoke vocal separator running on the unified [PlatformOnnxRuntime].
 *
 * Uses chunked 4096-point STFT (hop 1024, periodic Hann window, reflect-padded by `N_FFT/2`
 * for exact 1:1 sample timing with the source track), Wiener ratio masking for bins `0..1023`,
 * gentle high-frequency preservation (`0.85f`) for bins `1024..2048`, and exact Hann-squared
 * overlap-add iSTFT.
 */
object KaraokeStemSeparator {
    const val CACHE_SUBDIR: String = "karaoke-stems"
    const val SAMPLE_RATE: Int = 44_100

    private const val N_FFT: Int = 4096
    private const val LOG2_N_FFT: Int = 12
    private const val HALF_FFT: Int = N_FFT / 2
    private const val SPEC_BINS: Int = HALF_FFT + 1
    private const val HOP: Int = 1024
    private const val CHUNK_FRAMES: Int = 512
    private const val NUM_BINS: Int = 1024
    private const val HIGH_FREQ_MASK: Float = 0.85f
    private const val WIENER_EPS: Float = 1e-10f

    private val hannWindow: FloatArray by lazy {
        FloatArray(N_FFT) { n ->
            (0.5 * (1.0 - cos(2.0 * PI * n / N_FFT))).toFloat()
        }
    }

    private val hannWindowSq: FloatArray by lazy {
        val w = hannWindow
        FloatArray(N_FFT) { n -> w[n] * w[n] }
    }

    private val bitRevTable: IntArray by lazy {
        IntArray(N_FFT) { i ->
            var x = i
            var r = 0
            for (b in 0 until LOG2_N_FFT) {
                r = (r shl 1) or (x and 1)
                x = x ushr 1
            }
            r
        }
    }

    private val cosTable: FloatArray by lazy {
        FloatArray(HALF_FFT) { k ->
            cos(2.0 * PI * k / N_FFT).toFloat()
        }
    }

    private val sinTable: FloatArray by lazy {
        FloatArray(HALF_FFT) { k ->
            sin(2.0 * PI * k / N_FFT).toFloat()
        }
    }

    fun isReady(): Boolean = AiModelManager.isModelReady(AiModelId.Karaoke)

    fun cachedStemPath(trackId: String): String? {
        if (trackId.isBlank()) return null
        val path = stemFilePath(trackId)
        return if (PlatformAiStorage.fileSize(path) > 44L) path else null
    }

    fun releaseSessions() {
        PlatformOnnxRuntime.releaseSession(AiModelManager.SESSION_KARAOKE_ACC)
        PlatformOnnxRuntime.releaseSession(AiModelManager.SESSION_KARAOKE_VOC)
    }

    suspend fun separateTrack(
        trackId: String,
        urlOrPath: String,
        userAgent: String,
        onProgress: (Float) -> Unit = {},
    ): String? = withContext(Dispatchers.IO) {
        if (trackId.isBlank() || urlOrPath.isBlank() || !isReady()) return@withContext null

        cachedStemPath(trackId)?.let { existing ->
            onProgress(1f)
            return@withContext existing
        }

        AiInferenceCoordinator.withInferenceLock {
            cachedStemPath(trackId)?.let { existing ->
                onProgress(1f)
                return@withInferenceLock existing
            }

            onProgress(0.02f)
            var (inLeft, inRight) = PlatformStereoPcmDecoder.decodeStereo44k(
                trackId = trackId,
                urlOrPath = urlOrPath,
                userAgent = userAgent,
            )?.let { it.first as FloatArray? to it.second as FloatArray? }
                ?: return@withInferenceLock null

            val numSamples = min(inLeft!!.size, inRight!!.size)
            if (numSamples < SAMPLE_RATE) return@withInferenceLock null
            coroutineContext.ensureActive()
            onProgress(0.10f)

            val totalFrames = ((numSamples + HOP - 1) / HOP) + 1
            val numChunks = (totalFrames + CHUNK_FRAMES - 1) / CHUNK_FRAMES

            var outLeft: FloatArray? = FloatArray(numSamples)
            var outRight: FloatArray? = FloatArray(numSamples)

            try {
                val accPath = AiModelManager.modelFilePath(AiModelId.Karaoke, "accompaniment.fp16.onnx")
                val vocPath = AiModelManager.modelFilePath(AiModelId.Karaoke, "vocals.fp16.onnx")
                if (!PlatformOnnxRuntime.loadSession(AiModelManager.SESSION_KARAOKE_ACC, accPath)) {
                    return@withInferenceLock null
                }
                if (!PlatformOnnxRuntime.loadSession(AiModelManager.SESSION_KARAOKE_VOC, vocPath)) {
                    return@withInferenceLock null
                }
                coroutineContext.ensureActive()
                onProgress(0.15f)

                // Reusable per-chunk buffers (peak ~17 MB instead of whole-track STFT)
                val chunkReL = FloatArray(CHUNK_FRAMES * SPEC_BINS)
                val chunkImL = FloatArray(CHUNK_FRAMES * SPEC_BINS)
                val chunkReR = FloatArray(CHUNK_FRAMES * SPEC_BINS)
                val chunkImR = FloatArray(CHUNK_FRAMES * SPEC_BINS)
                val tensorInput = FloatArray(2 * CHUNK_FRAMES * NUM_BINS)
                val fftRe = FloatArray(N_FFT)
                val fftIm = FloatArray(N_FFT)

                val win = hannWindow
                val inputShape = longArrayOf(2L, 1L, CHUNK_FRAMES.toLong(), NUM_BINS.toLong())
                val chStride = CHUNK_FRAMES * NUM_BINS
                val srcL = inLeft ?: return@withInferenceLock null
                val srcR = inRight ?: return@withInferenceLock null
                val dstL = outLeft ?: return@withInferenceLock null
                val dstR = outRight ?: return@withInferenceLock null

                for (chunkIdx in 0 until numChunks) {
                    coroutineContext.ensureActive()

                    val frameStart = chunkIdx * CHUNK_FRAMES
                    val frameCount = min(CHUNK_FRAMES, totalFrames - frameStart)

                    // Zero-pad tail frames in the ONNX input tensor if this is a partial final chunk.
                    if (frameCount < CHUNK_FRAMES) {
                        tensorInput.fill(0f)
                    }

                    // 1. Forward STFT for Left & Right channels in this chunk
                    for (f in 0 until frameCount) {
                        val globalFrame = frameStart + f
                        val paddedStart = globalFrame * HOP
                        val specOff = f * SPEC_BINS
                        val magOffL = f * NUM_BINS
                        val magOffR = chStride + f * NUM_BINS

                        // Left channel
                        for (n in 0 until N_FFT) {
                            fftRe[n] = sampleReflected(srcL, numSamples, paddedStart + n - HALF_FFT) * win[n]
                            fftIm[n] = 0f
                        }
                        fftInPlace(fftRe, fftIm, inverse = false)
                        for (k in 0 until SPEC_BINS) {
                            val re = fftRe[k]
                            val im = fftIm[k]
                            chunkReL[specOff + k] = re
                            chunkImL[specOff + k] = im
                            if (k < NUM_BINS) {
                                tensorInput[magOffL + k] = sqrt(re * re + im * im)
                            }
                        }

                        // Right channel
                        for (n in 0 until N_FFT) {
                            fftRe[n] = sampleReflected(srcR, numSamples, paddedStart + n - HALF_FFT) * win[n]
                            fftIm[n] = 0f
                        }
                        fftInPlace(fftRe, fftIm, inverse = false)
                        for (k in 0 until SPEC_BINS) {
                            val re = fftRe[k]
                            val im = fftIm[k]
                            chunkReR[specOff + k] = re
                            chunkImR[specOff + k] = im
                            if (k < NUM_BINS) {
                                tensorInput[magOffR + k] = sqrt(re * re + im * im)
                            }
                        }
                    }

                    coroutineContext.ensureActive()

                    // 2. Run Spleeter accompaniment & vocals FP16 models
                    val inputTensor = OnnxTensorData.Float32(tensorInput, inputShape)
                    val accOut = PlatformOnnxRuntime.runSession(
                        sessionId = AiModelManager.SESSION_KARAOKE_ACC,
                        inputs = mapOf("x" to inputTensor),
                        outputNames = listOf("y"),
                    ) ?: return@withInferenceLock null
                    val accMag = (accOut["y"] as? OnnxTensorData.Float32)?.data ?: return@withInferenceLock null

                    coroutineContext.ensureActive()

                    val vocOut = PlatformOnnxRuntime.runSession(
                        sessionId = AiModelManager.SESSION_KARAOKE_VOC,
                        inputs = mapOf("x" to inputTensor),
                        outputNames = listOf("y"),
                    ) ?: return@withInferenceLock null
                    val vocMag = (vocOut["y"] as? OnnxTensorData.Float32)?.data ?: return@withInferenceLock null

                    if (accMag.size < 2 * chStride || vocMag.size < 2 * chStride) {
                        return@withInferenceLock null
                    }

                    // 3. Apply Wiener mask & overlap-add iSTFT into outLeft / outRight
                    for (f in 0 until frameCount) {
                        val globalFrame = frameStart + f
                        val signalStart = globalFrame * HOP - HALF_FFT
                        val specOff = f * SPEC_BINS
                        val magOffL = f * NUM_BINS
                        val magOffR = chStride + f * NUM_BINS

                        // Left channel iSTFT
                        reconstructFrame(
                            specRe = chunkReL,
                            specIm = chunkImL,
                            specOff = specOff,
                            accMag = accMag,
                            vocMag = vocMag,
                            magOff = magOffL,
                            fftRe = fftRe,
                            fftIm = fftIm,
                        )
                        overlapAdd(dstL, numSamples, signalStart, fftRe, win)

                        // Right channel iSTFT
                        reconstructFrame(
                            specRe = chunkReR,
                            specIm = chunkImR,
                            specOff = specOff,
                            accMag = accMag,
                            vocMag = vocMag,
                            magOff = magOffR,
                            fftRe = fftRe,
                            fftIm = fftIm,
                        )
                        overlapAdd(dstR, numSamples, signalStart, fftRe, win)
                    }

                    val chunkFrac = (chunkIdx + 1).toFloat() / numChunks.toFloat()
                    onProgress(0.15f + chunkFrac * 0.78f)
                }
            } finally {
                // Always free both Spleeter ONNX sessions & arenas before WAV encoding or on cancel/error
                releaseSessions()
            }

            // Drop decoded input PCM references before WAV allocation to lower peak heap
            inLeft = null
            inRight = null

            coroutineContext.ensureActive()

            // 4–5. Exact Hann-squared window normalization and 44,100 Hz 16-bit stereo PCM WAV encoding
            val wavBytes = normalizeAndEncodeWav(
                outLeft = outLeft,
                outRight = outRight,
                numSamples = numSamples,
                totalFrames = totalFrames,
            )
            outLeft = null
            outRight = null
            onProgress(0.95f)

            val destPath = stemFilePath(trackId)
            if (!PlatformAiStorage.writeBinaryFile(destPath, wavBytes)) {
                return@withInferenceLock null
            }

            onProgress(1f)
            destPath
        }
    }

    private fun normalizeAndEncodeWav(
        outLeft: FloatArray,
        outRight: FloatArray,
        numSamples: Int,
        totalFrames: Int,
    ): ByteArray {
        val winSq = hannWindowSq
        for (s in 0 until numSamples) {
            val p = s + HALF_FFT
            val fStart = max(0, (p - N_FFT + HOP) / HOP)
            val fEnd = min(totalFrames - 1, p / HOP)
            var norm = 0f
            for (f in fStart..fEnd) {
                val idx = p - f * HOP
                if (idx in 0 until N_FFT) {
                    norm += winSq[idx]
                }
            }
            if (norm > 1e-8f) {
                val invNorm = 1f / norm
                outLeft[s] *= invNorm
                outRight[s] *= invNorm
            }
        }
        return encodeStereoPcm16Wav(outLeft, outRight, numSamples, SAMPLE_RATE)
    }

    private fun stemFilePath(trackId: String): String {
        val safeId = buildString(trackId.length.coerceAtMost(96)) {
            for (ch in trackId) {
                if (length >= 96) break
                append(if (ch.isLetterOrDigit() || ch == '_' || ch == '-') ch else '_')
            }
        }.ifEmpty { "track" }
        return AiModelManager.cacheDirPath(CACHE_SUBDIR) + "/${safeId}_inst.wav"
    }

    private fun sampleReflected(src: FloatArray, len: Int, index: Int): Float {
        if (index in 0 until len) return src[index]
        if (len <= 1) return src[0]
        var i = index
        val period = 2 * (len - 1)
        if (i < 0) i = -i
        i %= period
        if (i >= len) i = period - i
        return src[i]
    }

    private fun reconstructFrame(
        specRe: FloatArray,
        specIm: FloatArray,
        specOff: Int,
        accMag: FloatArray,
        vocMag: FloatArray,
        magOff: Int,
        fftRe: FloatArray,
        fftIm: FloatArray,
    ) {
        for (k in 0 until NUM_BINS) {
            val a = accMag[magOff + k].coerceAtLeast(0f)
            val v = vocMag[magOff + k].coerceAtLeast(0f)
            val a2 = a * a
            val v2 = v * v
            val mask = a2 / (a2 + v2 + WIENER_EPS)
            fftRe[k] = specRe[specOff + k] * mask
            fftIm[k] = specIm[specOff + k] * mask
        }
        for (k in NUM_BINS until SPEC_BINS) {
            fftRe[k] = specRe[specOff + k] * HIGH_FREQ_MASK
            fftIm[k] = specIm[specOff + k] * HIGH_FREQ_MASK
        }
        fftIm[0] = 0f
        fftIm[HALF_FFT] = 0f
        // Hermitian symmetry for real-valued iFFT
        for (k in 1 until HALF_FFT) {
            fftRe[N_FFT - k] = fftRe[k]
            fftIm[N_FFT - k] = -fftIm[k]
        }
        fftInPlace(fftRe, fftIm, inverse = true)
    }

    private fun overlapAdd(
        dst: FloatArray,
        numSamples: Int,
        signalStart: Int,
        frameTime: FloatArray,
        win: FloatArray,
    ) {
        val nStart = max(0, -signalStart)
        val nEnd = min(N_FFT, numSamples - signalStart)
        for (n in nStart until nEnd) {
            dst[signalStart + n] += frameTime[n] * win[n]
        }
    }

    /**
     * Iterative in-place radix-2 Cooley-Tukey FFT / iFFT of length [N_FFT] (4096).
     */
    private fun fftInPlace(re: FloatArray, im: FloatArray, inverse: Boolean) {
        val bitRev = bitRevTable
        for (i in 0 until N_FFT) {
            val j = bitRev[i]
            if (i < j) {
                val tr = re[i]
                re[i] = re[j]
                re[j] = tr
                val ti = im[i]
                im[i] = im[j]
                im[j] = ti
            }
        }

        val cosT = cosTable
        val sinT = sinTable
        var len = 2
        while (len <= N_FFT) {
            val halfLen = len ushr 1
            val step = N_FFT / len
            var start = 0
            while (start < N_FFT) {
                for (j in 0 until halfLen) {
                    val idx = j * step
                    val wr = cosT[idx]
                    val wi = if (inverse) sinT[idx] else -sinT[idx]
                    val uIdx = start + j
                    val vIdx = uIdx + halfLen
                    val vr = re[vIdx]
                    val vi = im[vIdx]
                    val tr = wr * vr - wi * vi
                    val ti = wr * vi + wi * vr
                    val ur = re[uIdx]
                    val ui = im[uIdx]
                    re[uIdx] = ur + tr
                    im[uIdx] = ui + ti
                    re[vIdx] = ur - tr
                    im[vIdx] = ui - ti
                }
                start += len
            }
            len = len shl 1
        }

        if (inverse) {
            val invN = 1f / N_FFT.toFloat()
            for (i in 0 until N_FFT) {
                re[i] *= invN
                im[i] *= invN
            }
        }
    }

    private fun encodeStereoPcm16Wav(
        left: FloatArray,
        right: FloatArray,
        numSamples: Int,
        sampleRate: Int,
    ): ByteArray {
        val dataBytes = numSamples * 4
        val totalBytes = 44 + dataBytes
        val out = ByteArray(totalBytes)

        // RIFF header
        out[0] = 'R'.code.toByte()
        out[1] = 'I'.code.toByte()
        out[2] = 'F'.code.toByte()
        out[3] = 'F'.code.toByte()
        putIntLE(out, 4, 36 + dataBytes)
        out[8] = 'W'.code.toByte()
        out[9] = 'A'.code.toByte()
        out[10] = 'V'.code.toByte()
        out[11] = 'E'.code.toByte()

        // fmt chunk
        out[12] = 'f'.code.toByte()
        out[13] = 'm'.code.toByte()
        out[14] = 't'.code.toByte()
        out[15] = ' '.code.toByte()
        putIntLE(out, 16, 16) // PCM fmt chunk size
        putShortLE(out, 20, 1) // AudioFormat = 1 (PCM)
        putShortLE(out, 22, 2) // NumChannels = 2 (Stereo)
        putIntLE(out, 24, sampleRate)
        putIntLE(out, 28, sampleRate * 4) // ByteRate = sampleRate * 2ch * 2bytes
        putShortLE(out, 32, 4) // BlockAlign = 2ch * 2bytes
        putShortLE(out, 34, 16) // BitsPerSample = 16

        // data chunk
        out[36] = 'd'.code.toByte()
        out[37] = 'a'.code.toByte()
        out[38] = 't'.code.toByte()
        out[39] = 'a'.code.toByte()
        putIntLE(out, 40, dataBytes)

        var off = 44
        for (i in 0 until numSamples) {
            val l = (left[i].coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767)
            val r = (right[i].coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767)
            out[off++] = (l and 0xFF).toByte()
            out[off++] = ((l ushr 8) and 0xFF).toByte()
            out[off++] = (r and 0xFF).toByte()
            out[off++] = ((r ushr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun putIntLE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun putShortLE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }
}
