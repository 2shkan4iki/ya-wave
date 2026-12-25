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
        return directories
            .filter { it.isNotBlank() && File(it).isAbsolute }
            .firstNotNullOfOrNull { File(it, name).executablePath() }
    }

    private fun File.executablePath(): String? = if (isFile && canExecute()) absolutePath else null
}
