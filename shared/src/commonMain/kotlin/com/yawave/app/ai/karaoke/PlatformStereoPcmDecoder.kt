package com.yawave.app.ai.karaoke

/**
 * Cross-platform stereo 44,100 Hz PCM decoder for on-device Karaoke vocal separation.
 * Returns planar `(left, right)` float arrays normalized to `[-1f, 1f]`, or `null` on failure.
 */
expect object PlatformStereoPcmDecoder {
    suspend fun decodeStereo44k(
        trackId: String,
        urlOrPath: String,
        userAgent: String,
        maxDurationSec: Float = 600f,
    ): Pair<FloatArray, FloatArray>?
}
