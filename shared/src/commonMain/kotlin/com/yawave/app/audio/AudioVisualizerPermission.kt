package com.yawave.app.audio

/**
 * Requests runtime audio visualizer permission (`RECORD_AUDIO` on Android) only when
 * the user explicitly enables beat-reactive pulse visualizers.
 */
expect fun requestAudioVisualizerPermissionIfNeeded()
