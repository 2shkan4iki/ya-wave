package com.yawave.app.audio

actual object PlatformTrackAnalyzer {
    actual suspend fun analyzeTrack(
        trackId: String,
        urlOrPath: String,
        userAgent: String,
        durationHintSec: Float,
    ): TrackAudioProfile? = null
}
