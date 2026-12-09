package com.yawave.app.auth

import com.yawave.app.network.HttpClientFactory
import java.awt.Desktop
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest
import java.security.SecureRandom

private class DesktopTokenStorage : TokenStorage {
    private val configDir: Path by lazy {
        val home = System.getProperty("user.home") ?: "."
        val configBase = System.getenv("XDG_CONFIG_HOME")
            ?.takeIf { it.isNotBlank() }
            ?: Paths.get(home, ".config").toString()
        Paths.get(configBase, "yawave")
    }

    private val deviceIdPath: Path by lazy { configDir.resolve("device") }
    private val sessionFallbackPath: Path by lazy { configDir.resolve("session.json") }

    private val isLinux: Boolean by lazy {
        System.getProperty("os.name")?.lowercase()?.contains("linux") == true
    }

    override fun getOrCreateDeviceId(): String {
        val existing = runCatching {
            if (Files.exists(deviceIdPath)) {
                Files.readString(deviceIdPath).trim()
            } else {
                null
            }
        }.getOrNull()

        if (!existing.isNullOrBlank() && existing.length == 32 && existing.all { it in '0'..'9' || it in 'a'..'f' }) {
            return existing
        }

        val generated = generateMd5HexId()
        try {
            Files.createDirectories(configDir)
            Files.writeString(deviceIdPath, generated)
            restrictPermissions(deviceIdPath)
        } catch (_: Exception) {
            // Игнорируем ошибку записи, вернём сгенерированный ID для текущей сессии
        }
        return generated
    }

    override fun loadSession(): AuthSession? {
        val raw = loadFromSecretTool() ?: loadFromFallbackFile() ?: return null
        return runCatching {
            HttpClientFactory.json.decodeFromString<AuthSession>(raw)
        }.getOrNull()
    }

    override fun saveSession(session: AuthSession) {
        val payload = HttpClientFactory.json.encodeToString(AuthSession.serializer(), session)
        if (saveToSecretTool(payload)) {
            deleteFallbackFile()
            return
        }
        try {
            Files.createDirectories(configDir)
            Files.writeString(sessionFallbackPath, payload)
            restrictPermissions(sessionFallbackPath)
        } catch (_: Exception) {
            // Не роняем UI при ошибке файловой системы
        }
    }

    override fun clearSession() {
        clearFromSecretTool()
        deleteFallbackFile()
    }

    private fun generateMd5HexId(): String {
        val randomBytes = ByteArray(32)
        SecureRandom().nextBytes(randomBytes)
        val md5 = MessageDigest.getInstance("MD5").digest(randomBytes)
        return md5.joinToString("") { byte -> "%02x".format(byte) }
    }

    private fun restrictPermissions(path: Path) {
        try {
            Files.setPosixFilePermissions(
                path,
                setOf(
                    PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE,
                ),
            )
        } catch (_: Exception) {
            // На Windows POSIX-права не поддерживаются
        }
    }

    private fun loadFromSecretTool(): String? {
        if (!isLinux) return null
        return try {
            val process = ProcessBuilder(
                "secret-tool", "lookup", "service", "yawave", "account", "oauth_session",
            ).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText().trim()
            if (process.waitFor() == 0 && output.isNotEmpty()) output else null
        } catch (_: Exception) {
            null
        }
    }

    private fun saveToSecretTool(payload: String): Boolean {
        if (!isLinux) return false
        return try {
            val process = ProcessBuilder(
                "secret-tool", "store", "--label=YaWave Session",
                "service", "yawave", "account", "oauth_session",
            ).start()
            process.outputStream.bufferedWriter().use { writer ->
                writer.write(payload)
            }
            process.waitFor() == 0
        } catch (_: Exception) {
            false
        }
    }

    private fun clearFromSecretTool() {
        if (!isLinux) return
        try {
            ProcessBuilder(
                "secret-tool", "clear", "service", "yawave", "account", "oauth_session",
            ).start().waitFor()
        } catch (_: Exception) {
            // secret-tool может отсутствовать
        }
    }

    private fun loadFromFallbackFile(): String? {
        return try {
            if (!Files.exists(sessionFallbackPath)) return null
            Files.readString(sessionFallbackPath).trim().takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    private fun deleteFallbackFile() {
        try {
            Files.deleteIfExists(sessionFallbackPath)
        } catch (_: Exception) {
            // Игнорируем
        }
    }
}

actual fun createTokenStorage(): TokenStorage = DesktopTokenStorage()

actual fun openBrowserUrl(url: String): Boolean {
    try {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            Desktop.getDesktop().browse(URI(url))
            return true
        }
    } catch (_: Exception) {
        // Fallback на системную утилиту ниже
    }
    val os = System.getProperty("os.name")?.lowercase() ?: ""
    return try {
        val cmd = when {
            os.contains("linux") -> listOf("xdg-open", url)
            os.contains("mac") -> listOf("open", url)
            os.contains("win") -> listOf("rundll32", "url.dll,FileProtocolHandler", url)
            else -> return false
        }
        ProcessBuilder(cmd).start()
        true
    } catch (_: Exception) {
        false
    }
}

actual fun currentEpochSeconds(): Long = System.currentTimeMillis() / 1_000L
