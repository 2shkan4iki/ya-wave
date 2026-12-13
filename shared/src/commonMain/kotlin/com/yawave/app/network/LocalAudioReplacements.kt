package com.yawave.app.network

data class LocalZipStats(
    val tracks: Int,
    val hasMetadata: Boolean = false,
)

/**
 * Cross-platform storage, ZIP export/import, and native file pickers for local track audio replacements
 * (compatible with FckYMusic `fckcensor/tracks/<trackId>.<ext>` + `local.json` layout).
 */
expect object LocalAudioReplacements {
    fun localAudioPath(trackId: String): String?
    fun readLocalAudioBytes(path: String): ByteArray?
    fun hasLocalAudio(trackId: String): Boolean
    fun hasAnyLocalReplacements(): Boolean
    fun replaceTrackAudio(trackId: String, sourcePath: String): Result<String>
    fun removeLocalAudio(trackId: String): Result<Boolean>
    fun exportLocalZip(dstPath: String): Result<LocalZipStats>
    fun importLocalZip(srcPath: String): Result<LocalZipStats>
    fun pickAudioFileAsync(title: String, onResult: (String?) -> Unit)
    fun pickZipSaveAsync(title: String, defaultFileName: String, onResult: (String?) -> Unit)
    fun pickZipOpenAsync(title: String, onResult: (String?) -> Unit)
}
