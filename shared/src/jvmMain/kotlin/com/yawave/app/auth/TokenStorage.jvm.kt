package com.yawave.app.auth

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.win32.StdCallLibrary
import com.yawave.app.desktopConfigDir
import com.yawave.app.network.ApiCrypto
import com.yawave.app.network.HttpClientFactory
import com.yawave.app.sync.host.SessionTokenValidator
import java.awt.Desktop
import java.net.URI
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.Base64
import java.util.concurrent.TimeUnit

internal open class Win32DataBlob : Structure() {
    @JvmField var cbData: Int = 0
    @JvmField var pbData: Pointer? = null

    override fun getFieldOrder(): List<String> = listOf("cbData", "pbData")
}

internal interface Win32Crypt32 : StdCallLibrary {
    fun CryptProtectData(
        pDataIn: Win32DataBlob,
        szDataDescr: WString?,
        pOptionalEntropy: Win32DataBlob?,
        pvReserved: Pointer?,
        pPromptStruct: Pointer?,
        dwFlags: Int,
        pDataOut: Win32DataBlob,
    ): Boolean

    fun CryptUnprotectData(
        pDataIn: Win32DataBlob,
        ppszDataDescr: Pointer?,
        pOptionalEntropy: Win32DataBlob?,
        pvReserved: Pointer?,
        pPromptStruct: Pointer?,
        dwFlags: Int,
        pDataOut: Win32DataBlob,
    ): Boolean
}

internal interface Win32Kernel32 : StdCallLibrary {
    fun LocalFree(hMem: Pointer?): Pointer?
}

private object WindowsDpapi {
    private const val CRYPTPROTECT_UI_FORBIDDEN = 0x1

    private val crypt32: Win32Crypt32? by lazy {
        runCatching { Native.load("Crypt32", Win32Crypt32::class.java) }.getOrNull()
    }

    private val kernel32: Win32Kernel32? by lazy {
        runCatching { Native.load("Kernel32", Win32Kernel32::class.java) }.getOrNull()
    }

    fun protect(plaintext: ByteArray): ByteArray? {
        val c32 = crypt32 ?: return null
        val k32 = kernel32 ?: return null
        val inMem = if (plaintext.isNotEmpty()) {
            Memory(plaintext.size.toLong()).apply { write(0, plaintext, 0, plaintext.size) }
        } else {
            null
        }
        val dataIn = Win32DataBlob().apply {
            cbData = plaintext.size
            pbData = inMem
        }
        val dataOut = Win32DataBlob()
        val ok = c32.CryptProtectData(
            dataIn,
            null,
            null,
            null,
            null,
            CRYPTPROTECT_UI_FORBIDDEN,
            dataOut,
        )
        if (!ok) return null
        return try {
            val outPtr = dataOut.pbData ?: return null
            if (dataOut.cbData <= 0) ByteArray(0) else outPtr.getByteArray(0, dataOut.cbData)
        } finally {
            dataOut.pbData?.let { k32.LocalFree(it) }
        }
    }

    fun unprotect(protectedBytes: ByteArray): ByteArray? {
        val c32 = crypt32 ?: return null
        val k32 = kernel32 ?: return null
        if (protectedBytes.isEmpty()) return null
        val inMem = Memory(protectedBytes.size.toLong()).apply {
            write(0, protectedBytes, 0, protectedBytes.size)
        }
        val dataIn = Win32DataBlob().apply {
            cbData = protectedBytes.size
            pbData = inMem
        }
        val dataOut = Win32DataBlob()
        val ok = c32.CryptUnprotectData(
            dataIn,
            null,
            null,
            null,
            null,
            CRYPTPROTECT_UI_FORBIDDEN,
            dataOut,
        )
        if (!ok) return null
        return try {
            val outPtr = dataOut.pbData ?: return null
            if (dataOut.cbData <= 0) ByteArray(0) else outPtr.getByteArray(0, dataOut.cbData)
        } finally {
            dataOut.pbData?.let { k32.LocalFree(it) }
        }
    }
}

private class DesktopTokenStorage : TokenStorage {
    @Volatile
    private var cachedDeviceId: String? = null
    private val deviceIdLock = Any()

    private val configDir: Path by lazy { desktopConfigDir() }

    private val deviceIdPath: Path by lazy { configDir.resolve("device") }
    private val sessionFallbackPath: Path by lazy { configDir.resolve("session.json") }

    private val osName: String by lazy {
        System.getProperty("os.name")?.lowercase().orEmpty()
    }

    private val isLinux: Boolean by lazy { osName.contains("linux") }
    private val isMac: Boolean by lazy { osName.contains("mac") }
    private val isWindows: Boolean by lazy { osName.contains("win") }

    override fun getOrCreateDeviceId(): String {
        cachedDeviceId?.let { return it }
        synchronized(deviceIdLock) {
            cachedDeviceId?.let { return it }
            val existing = runCatching {
                if (Files.exists(deviceIdPath)) {
                    Files.readString(deviceIdPath).trim()
                } else {
                    null
                }
            }.getOrNull()

            if (!existing.isNullOrBlank() && existing.length == 32 && existing.all { it in '0'..'9' || it in 'a'..'f' }) {
                cachedDeviceId = existing
                return existing
            }

            val generated = SessionTokenValidator.generateToken(16)
            cachedDeviceId = generated
            try {
                writePrivateFileAtomically(deviceIdPath, generated)
            } catch (_: Exception) {
                // Ignore write errors and return the generated ID for the current session
            }
            return generated
        }
    }

    override fun loadSession(): AuthSession? {
        if (isWindows) {
            val rawFile = loadFromFallbackFile() ?: return null
            return if (rawFile.startsWith(DPAPI_PREFIX)) {
                val protectedBytes = runCatching {
                    Base64.getDecoder().decode(rawFile.removePrefix(DPAPI_PREFIX))
                }.getOrNull() ?: return null
                val plainBytes = WindowsDpapi.unprotect(protectedBytes) ?: return null
                runCatching {
                    HttpClientFactory.json.decodeFromString<AuthSession>(String(plainBytes, Charsets.UTF_8))
                }.getOrNull()
            } else {
                // Legacy plaintext session JSON: parse and migrate to DPAPI transparently.
                val session = runCatching {
                    HttpClientFactory.json.decodeFromString<AuthSession>(rawFile)
                }.getOrNull() ?: return null
                saveSession(session)
                session
            }
        }
        val raw = when {
            isLinux -> loadFromSecretTool() ?: loadFromFallbackFile()
            isMac -> loadFromKeychain() ?: loadFromFallbackFile()
            else -> loadFromFallbackFile()
        } ?: return null
        return runCatching {
            HttpClientFactory.json.decodeFromString<AuthSession>(raw)
        }.getOrNull()
    }

    override fun saveSession(session: AuthSession) {
        val payload = HttpClientFactory.json.encodeToString(AuthSession.serializer(), session)
        if (isWindows) {
            val protectedBytes = WindowsDpapi.protect(payload.toByteArray(Charsets.UTF_8)) ?: return
            val encoded = DPAPI_PREFIX + Base64.getEncoder().encodeToString(protectedBytes)
            try {
                writePrivateFileAtomically(sessionFallbackPath, encoded)
            } catch (_: Exception) {
                // Do not crash the UI on filesystem errors
            }
            return
        }
        if (isLinux && saveToSecretTool(payload)) {
            deleteFallbackFile()
            return
        }
        if (isMac && saveToKeychain(payload)) {
            deleteFallbackFile()
            return
        }
        try {
            writePrivateFileAtomically(sessionFallbackPath, payload)
        } catch (_: Exception) {
            // Do not crash the UI on filesystem errors
        }
    }

    override fun clearSession() {
        if (isLinux) clearFromSecretTool()
        if (isMac) clearFromKeychain()
        deleteFallbackFile()
    }

    private fun ensureConfigDir() {
        val isPosix = configDir.fileSystem.supportedFileAttributeViews().contains("posix")
        if (isPosix) {
            val dirPerms = PosixFilePermissions.fromString("rwx------")
            Files.createDirectories(configDir, PosixFilePermissions.asFileAttribute(dirPerms))
            runCatching { Files.setPosixFilePermissions(configDir, dirPerms) }
        } else {
            Files.createDirectories(configDir)
        }
    }

    private fun writePrivateFileAtomically(target: Path, content: String) {
        ensureConfigDir()
        val bytes = content.toByteArray(Charsets.UTF_8)
        val isPosix = configDir.fileSystem.supportedFileAttributeViews().contains("posix")
        val temp = if (isPosix) {
            val filePerms = PosixFilePermissions.fromString("rw-------")
            Files.createTempFile(configDir, ".session-", ".tmp", PosixFilePermissions.asFileAttribute(filePerms))
        } else {
            Files.createTempFile(configDir, ".session-", ".tmp")
        }
        try {
            Files.write(temp, bytes)
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: Throwable) {
            runCatching { Files.deleteIfExists(temp) }
            throw e
        }
    }

    private fun loadFromKeychain(): String? {
        if (!isMac) return null
        return try {
            val process = ProcessBuilder("security", "-i")
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            process.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write("find-generic-password -a $KEYCHAIN_ACCOUNT -s $KEYCHAIN_SERVICE -w\n")
            }
            val output = process.inputStream.bufferedReader(Charsets.UTF_8).readText().trim()
            if (!process.waitFor(PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return null
            }
            if (process.exitValue() != 0 || output.isEmpty()) return null
            if (output.startsWith(KEYCHAIN_B64_PREFIX)) {
                val decoded = Base64.getDecoder().decode(output.removePrefix(KEYCHAIN_B64_PREFIX))
                String(decoded, Charsets.UTF_8)
            } else {
                output
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun saveToKeychain(payload: String): Boolean {
        if (!isMac) return false
        return try {
            val encoded = KEYCHAIN_B64_PREFIX + Base64.getEncoder().encodeToString(payload.toByteArray(Charsets.UTF_8))
            val process = ProcessBuilder("security", "-i")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            process.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write("add-generic-password -U -a $KEYCHAIN_ACCOUNT -s $KEYCHAIN_SERVICE -w $encoded\n")
            }
            if (!process.waitFor(PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return false
            }
            process.exitValue() == 0
        } catch (_: Exception) {
            false
        }
    }

    private fun clearFromKeychain() {
        if (!isMac) return
        try {
            val process = ProcessBuilder("security", "-i")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            process.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write("delete-generic-password -a $KEYCHAIN_ACCOUNT -s $KEYCHAIN_SERVICE\n")
            }
            if (!process.waitFor(PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly()
            }
        } catch (_: Exception) {
            // security CLI unavailable or entry missing
        }
    }

    private fun loadFromSecretTool(): String? {
        if (!isLinux) return null
        return try {
            val process = ProcessBuilder(
                "secret-tool", "lookup", "service", "yawave", "account", "oauth_session",
            ).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText().trim()
            if (!process.waitFor(PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return null
            }
            if (process.exitValue() == 0 && output.isNotEmpty()) output else null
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
            )
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            process.outputStream.bufferedWriter().use { writer ->
                writer.write(payload)
            }
            if (!process.waitFor(PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return false
            }
            process.exitValue() == 0
        } catch (_: Exception) {
            false
        }
    }

    private fun clearFromSecretTool() {
        if (!isLinux) return
        try {
            val process = ProcessBuilder(
                "secret-tool", "clear", "service", "yawave", "account", "oauth_session",
            )
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            if (!process.waitFor(PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly()
            }
        } catch (_: Exception) {
            // secret-tool may not be installed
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
            // Ignore
        }
    }

    private companion object {
        const val DPAPI_PREFIX = "dpapi:v1:"
        const val KEYCHAIN_B64_PREFIX = "b64:v1:"
        const val KEYCHAIN_SERVICE = "yawave"
        const val KEYCHAIN_ACCOUNT = "oauth_session"
        const val PROCESS_TIMEOUT_SECONDS = 10L
    }
}

actual fun createTokenStorage(): TokenStorage = DesktopTokenStorage()

actual fun openBrowserUrl(url: String): Boolean {
    val safeUrl = ApiCrypto.browserUrl(url) ?: return false
    try {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            Desktop.getDesktop().browse(URI(safeUrl))
            return true
        }
    } catch (_: Exception) {
        // Fall back to system opener below
    }
    val os = System.getProperty("os.name")?.lowercase() ?: ""
    return try {
        val cmd = when {
            os.contains("linux") -> listOf("xdg-open", safeUrl)
            os.contains("mac") -> listOf("open", "--", safeUrl)
            os.contains("win") -> listOf("rundll32", "url.dll,FileProtocolHandler", safeUrl)
            else -> return false
        }
        ProcessBuilder(cmd).start()
        true
    } catch (_: Exception) {
        false
    }
}

actual fun currentEpochSeconds(): Long = System.currentTimeMillis() / 1_000L

actual fun currentEpochMillis(): Long = System.currentTimeMillis()
