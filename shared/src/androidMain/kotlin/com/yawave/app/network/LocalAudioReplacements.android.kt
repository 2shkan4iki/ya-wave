package com.yawave.app.network

actual object LocalAudioReplacements {
    actual fun localAudioPath(trackId: String): String? = null
    actual fun readLocalAudioBytes(path: String): ByteArray? = null
    actual fun hasLocalAudio(trackId: String): Boolean = false
    actual fun hasAnyLocalReplacements(): Boolean = false
    actual fun replaceTrackAudio(trackId: String, sourcePath: String): Result<String> =
        Result.failure(UnsupportedOperationException("Not supported on Android yet"))
    actual fun removeLocalAudio(trackId: String): Result<Boolean> = Result.success(false)
    actual fun exportLocalZip(dstPath: String): Result<LocalZipStats> =
        Result.failure(UnsupportedOperationException("Not supported on Android yet"))
    actual fun importLocalZip(srcPath: String): Result<LocalZipStats> =
        Result.failure(UnsupportedOperationException("Not supported on Android yet"))
    actual fun pickAudioFileAsync(title: String, onResult: (String?) -> Unit) = onResult(null)
    actual fun pickZipSaveAsync(title: String, defaultFileName: String, onResult: (String?) -> Unit) = onResult(null)
    actual fun pickZipOpenAsync(title: String, onResult: (String?) -> Unit) = onResult(null)
}
