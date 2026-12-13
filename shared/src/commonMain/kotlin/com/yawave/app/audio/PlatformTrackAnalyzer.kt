package com.yawave.app.audio

expect object PlatformTrackAnalyzer {
    suspend fun analyzeTrack(
        trackId: String,
        urlOrPath: String,
        userAgent: String,
        durationHintSec: Float,
    ): TrackAudioProfile?
}
