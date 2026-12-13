package com.yawave.app.audio

import java.io.File

internal val isWindowsDesktop = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

// Windows can lose characters outside the active code page in JVM command-line properties.
internal val windowsLauncher: File? by lazy {
    if (!isWindowsDesktop) return@lazy null
    ProcessHandle.current().info().command().orElse(null)?.let(::File)
        ?.takeIf { it.name.equals("YaWave.exe", ignoreCase = true) }
        ?: System.getProperty("jpackage.app-path")?.let(::File)?.takeIf { it.isFile }
}

internal class DesktopMediaTools(
    val windows: Boolean = isWindowsDesktop,
    private val resources: String? = System.getProperty("compose.application.resources.dir"),
    private val path: String = System.getenv("PATH").orEmpty(),
    private val launcher: File? = windowsLauncher,
) {
    // The mpv backend uses Unix domain sockets for IPC.
    fun mpv(): String? = if (windows) null else findExecutable("mpv")

    fun ffmpeg(): String? {
        if (windows) {
            if (!resources.isNullOrBlank()) File(resources, "ffmpeg/ffmpeg.exe").executablePath()?.let { return it }
            launcher?.parentFile?.resolve("app/resources/ffmpeg/ffmpeg.exe")?.executablePath()?.let { return it }
        }
        return findExecutable(if (windows) "ffmpeg.exe" else "ffmpeg")
    }

    private fun findExecutable(name: String): String? {
        val entries = path.splitToSequence(if (windows) ';' else File.pathSeparatorChar)
        val directories = if (windows) {
            entries.map { it.trim().removeSurrounding("\"") }
        } else {
            entries + sequenceOf("/usr/bin", "/usr/local/bin", "/opt/homebrew/bin")
        }
        return directories.filter { it.isNotBlank() }.firstNotNullOfOrNull { File(it, name).executablePath() }
    }

    private fun File.executablePath(): String? = if (isFile && canExecute()) absolutePath else null
}

internal fun ffmpegAudioCommand(
    executable: String,
    url: String,
    userAgent: String,
    startSec: Float,
    normalizeVolume: Boolean,
    windows: Boolean = isWindowsDesktop,
): List<String> = buildList {
    addAll(listOf(executable, "-nostdin", "-loglevel", "error"))
    if (userAgent.isNotEmpty() && (url.startsWith("https://", true) || url.startsWith("http://", true))) {
        addAll(listOf("-user_agent", userAgent))
    }
    if (startSec > 0.05f) addAll(listOf("-ss", startSec.toString()))
    // The bundled Windows build includes FFmpeg's native resampler, without libsoxr.
    val resampler = if (windows) "aresample=resampler=swr" else "aresample=resampler=soxr:precision=28"
    val filters = if (normalizeVolume) "dynaudnorm=f=150:g=15:p=0.9,$resampler" else resampler
    addAll(listOf("-i", url, "-af", filters, "-f", "s16le", "-acodec", "pcm_s16le", "-ar", "48000", "-ac", "2", "pipe:1"))
}
