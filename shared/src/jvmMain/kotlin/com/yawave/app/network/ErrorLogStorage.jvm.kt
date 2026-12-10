package com.yawave.app.network

import java.awt.Desktop
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardOpenOption
import java.time.Instant

actual object ErrorLogStorage {
    private val TOKEN_REGEX = Regex("""(?i)(OAuth\s+|Authorization:\s*OAuth\s+|access_token=)[A-Za-z0-9._\-]+""")

    internal fun logPath(): Path {
        val home = System.getProperty("user.home") ?: "."
        val configBase = System.getenv("XDG_CONFIG_HOME")
            ?.takeIf { it.isNotBlank() }
            ?: Paths.get(home, ".config").toString()
        return Paths.get(configBase, "yawave", "errors.log")
    }

    internal fun sanitize(text: String): String =
        TOKEN_REGEX.replace(text) { match -> "${match.groupValues[1]}<redacted>" }

    actual fun hasErrors(): Boolean {
        val path = logPath()
        if (!Files.isRegularFile(path)) return false
        val text = runCatching { Files.readString(path).trim() }.getOrNull().orEmpty()
        if (text.isEmpty() || text == "Ошибок не зафиксировано." || text == "No errors recorded.") {
            runCatching { Files.deleteIfExists(path) }.let {}
            return false
        }
        return true
    }

    actual fun appendError(message: String) {
        val line = "[${Instant.now()}] ${sanitize(message.trim())}\n"
        runCatching {
            val path = logPath()
            path.parent?.let { Files.createDirectories(it) }
            Files.writeString(
                path,
                line,
                StandardOpenOption.CREATE,
                StandardOpenOption.APPEND,
            )
        }.let {}
    }

    actual fun openErrorLog(): Result<String> = runCatching {
        val path = logPath()
        require(Files.isRegularFile(path) && Files.size(path) > 0L) { "Log file is empty" }
        val os = System.getProperty("os.name").orEmpty().lowercase()
        val opened = when {
            os.contains("linux") -> runCatching {
                ProcessBuilder("xdg-open", path.toAbsolutePath().toString()).start()
                true
            }.getOrDefault(false)
            os.contains("mac") -> runCatching {
                ProcessBuilder("open", path.toAbsolutePath().toString()).start()
                true
            }.getOrDefault(false)
            Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN) -> runCatching {
                Desktop.getDesktop().open(path.toFile())
                true
            }.getOrDefault(false)
            else -> false
        }
        if (!opened) {
            runCatching {
                if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(path.toFile())
            }.let {}
        }
        path.toAbsolutePath().toString()
    }
}
