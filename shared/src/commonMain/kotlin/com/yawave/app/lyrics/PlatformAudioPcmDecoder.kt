package com.yawave.app.lyrics

/**
 * Decodes a local file or remote HTTP audio URL into mono float PCM in [-1f, 1f].
 */
expect object PlatformAudioPcmDecoder {
    suspend fun decodeMono(
        trackId: String,
        urlOrPath: String,
        userAgent: String,
        sampleRate: Int,
        maxDurationSec: Float = 900f,
    ): FloatArray?

    suspend fun decodeMono16k(
        trackId: String,
        urlOrPath: String,
        userAgent: String,
        maxDurationSec: Float = 900f,
    ): FloatArray?
}
