package com.yawave.app.network

import com.yawave.app.desktopConfigDir
import java.awt.Desktop
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions
import java.time.Instant

actual object ErrorLogStorage {
    private const val MAX_LOG_BYTES = 1L * 1024L * 1024L
    private const val PLACEHOLDER_CHECK_MAX_BYTES = 128L

    private val COOKIE_REGEX = Regex("""(?i)(\bCookie:\s*)[^\r\n]+""")
    private val JSON_SECRET_REGEX = Regex(
        """(?i)("(?:access_token|refresh_token|client_secret)"\s*:\s*")[^"\r\n]+(")""",
    )
    private val QUERY_SECRET_REGEX = Regex(
        """(?i)(\b(?:access_token|refresh_token|client_secret)=)[^\s&"';,]+""",
    )
    private val AUTH_SCHEME_REGEX = Regex(
        """(?i)((?:\bAuthorization:\s*)?\b(?:OAuth|Bearer)\s+)[^\s"',;]+""",
    )

    private val IS_POSIX: Boolean =
        runCatching { FileSystems.getDefault().supportedFileAttributeViews().contains("posix") }
            .getOrDefault(false)

    private val OWNER_DIR_PERMS: Set<PosixFilePermission> =
        PosixFilePermissions.fromString("rwx------")

    private val OWNER_FILE_PERMS: Set<PosixFilePermission> =
        PosixFilePermissions.fromString("rw-------")

    internal fun logPath(): Path = desktopConfigDir().resolve("errors.log")

    internal fun sanitize(text: String): String {
        var out = COOKIE_REGEX.replace(text) { match -> "${match.groupValues[1]}<redacted>" }
        out = JSON_SECRET_REGEX.replace(out) { match -> "${match.groupValues[1]}<redacted>${match.groupValues[2]}" }
        out = QUERY_SECRET_REGEX.replace(out) { match -> "${match.groupValues[1]}<redacted>" }
        out = AUTH_SCHEME_REGEX.replace(out) { match -> "${match.groupValues[1]}<redacted>" }
        return out
    }

    private fun restrictPermissions(path: Path, perms: Set<PosixFilePermission>) {
        if (!IS_POSIX) return
        runCatching { Files.setPosixFilePermissions(path, perms) }
    }

    private fun ensurePrivateLogFile(path: Path) {
        path.parent?.let { parent ->
            if (IS_POSIX) {
                runCatching {
                    Files.createDirectories(parent, PosixFilePermissions.asFileAttribute(OWNER_DIR_PERMS))
                }.getOrElse {
                    Files.createDirectories(parent)
                }
                restrictPermissions(parent, OWNER_DIR_PERMS)
            } else {
                Files.createDirectories(parent)
            }
        }
        if (!Files.exists(path)) {
            try {
                if (IS_POSIX) {
                    Files.createFile(path, PosixFilePermissions.asFileAttribute(OWNER_FILE_PERMS))
                } else {
                    Files.createFile(path)
                }
            } catch (_: FileAlreadyExistsException) {
                restrictPermissions(path, OWNER_FILE_PERMS)
            }
        } else {
            restrictPermissions(path, OWNER_FILE_PERMS)
        }
    }

    actual fun hasErrors(): Boolean {
        val path = logPath()
        if (!Files.isRegularFile(path)) return false
        val size = runCatching { Files.size(path) }.getOrNull() ?: return false
        if (size == 0L) {
            runCatching { Files.deleteIfExists(path) }.let {}
            return false
        }
        if (size <= PLACEHOLDER_CHECK_MAX_BYTES) {
            val text = runCatching { Files.readString(path).trim() }.getOrNull().orEmpty()
            if (text.isEmpty() || text == "Ошибок не зафиксировано." || text == "No errors recorded.") {
                runCatching { Files.deleteIfExists(path) }.let {}
                return false
            }
        }
        return true
    }

    private fun rotateIfNeeded(path: Path) {
        if (!Files.isRegularFile(path)) return
        val size = runCatching { Files.size(path) }.getOrNull() ?: return
        if (size < MAX_LOG_BYTES) return
        val backup = path.resolveSibling("${path.fileName}.1")
        runCatching {
            Files.move(path, backup, StandardCopyOption.REPLACE_EXISTING)
            restrictPermissions(backup, OWNER_FILE_PERMS)
        }.onFailure {
            runCatching { Files.deleteIfExists(path) }
        }
    }

    actual fun appendError(message: String) {
        val line = "[${Instant.now()}] ${sanitize(message.trim())}\n"
        runCatching {
            val path = logPath()
            rotateIfNeeded(path)
            ensurePrivateLogFile(path)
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
