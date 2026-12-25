package com.yawave.app.update

import com.yawave.app.auth.openBrowserUrl
import io.ktor.client.HttpClient
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import kotlin.system.exitProcess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

actual object PlatformUpdateInstaller {
    private val HEX_CHARS = "0123456789abcdef".toCharArray()

    private val osName: String
        get() = System.getProperty("os.name")?.lowercase().orEmpty()

    private val isWindows: Boolean
        get() = osName.contains("win")

    private val isLinux: Boolean
        get() = osName.contains("linux")

    actual fun preferredAssetKeys(): List<String> = when {
        isWindows -> listOf("windows_exe")
        isLinux -> preferredLinuxAssetKeys()
        else -> emptyList()
    }

    actual fun canDirectInstall(): Boolean = isWindows || isLinux

    actual suspend fun downloadAndInstall(
        client: HttpClient,
        info: UpdateInfo,
        onProgress: (Float?) -> Unit,
    ): UpdateInstallResult = withContext(Dispatchers.IO) {
        val asset = info.asset
        val safeName = asset?.let { sanitizeUpdateAssetName(it.name) }
        if (asset == null || safeName == null || !isValidSha256Hex(asset.sha256) || !isTrustedUpdateAssetUrl(asset.url)) {
            openBrowserUrl(info.releaseUrl)
            return@withContext UpdateInstallResult.OpenedReleasePage
        }

        val targetDir = resolveDownloadDir(safeName)
        targetDir.mkdirs()
        val normalizedDir = targetDir.toPath().toAbsolutePath().normalize()
        val tempFile = File(targetDir, "$safeName.part")
        val finalFile = File(targetDir, safeName)
        val normalizedTemp = tempFile.toPath().toAbsolutePath().normalize()
        val normalizedFinal = finalFile.toPath().toAbsolutePath().normalize()
        if (!normalizedTemp.startsWith(normalizedDir) || !normalizedFinal.startsWith(normalizedDir)) {
            return@withContext UpdateInstallResult.Failed("Invalid update asset path")
        }

        try {
            FileOutputStream(tempFile).use { out ->
                downloadUpdateAssetStream(
                    client = client,
                    asset = asset,
                    writeChunk = { buf, len -> out.write(buf, 0, len) },
                    onProgress = onProgress,
                )
            }
            val actualHash = sha256Hex(tempFile)
            if (!actualHash.equals(asset.sha256, ignoreCase = true)) {
                tempFile.delete()
                return@withContext UpdateInstallResult.Failed("SHA-256 mismatch")
            }
            Files.move(tempFile.toPath(), finalFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (e: CancellationException) {
            tempFile.delete()
            throw e
        } catch (e: Throwable) {
            tempFile.delete()
            return@withContext UpdateInstallResult.Failed(e.message ?: "Download failed")
        }

        launchDownloadedAsset(finalFile, info)
    }

    private fun preferredLinuxAssetKeys(): List<String> {
        val runningAppImage = !System.getenv("APPIMAGE").isNullOrBlank()
        return when {
            runningAppImage -> listOf("linux_appimage", "linux_arch", "linux_deb", "linux_rpm")
            File("/etc/arch-release").exists() -> listOf("linux_arch", "linux_appimage", "linux_deb", "linux_rpm")
            File("/etc/debian_version").exists() -> listOf("linux_deb", "linux_appimage", "linux_rpm", "linux_arch")
            File("/etc/redhat-release").exists() || File("/etc/fedora-release").exists() ->
                listOf("linux_rpm", "linux_appimage", "linux_deb", "linux_arch")
            else -> listOf("linux_appimage", "linux_deb", "linux_rpm", "linux_arch")
        }
    }

    private fun launchDownloadedAsset(finalFile: File, info: UpdateInfo): UpdateInstallResult = when {
        isWindows && finalFile.name.endsWith(".exe", ignoreCase = true) -> {
            ProcessBuilder(finalFile.absolutePath, "/CLOSEAPPLICATIONS", "/RESTARTAPPLICATIONS").start()
            exitProcess(0)
        }
        isLinux && finalFile.name.endsWith(".AppImage", ignoreCase = true) -> {
            finalFile.setExecutable(true, true)
            val currentAppImage = System.getenv("APPIMAGE")?.takeIf { it.isNotBlank() }?.let(::File)
            if (currentAppImage != null && currentAppImage.exists()) {
                Files.move(
                    finalFile.toPath(),
                    currentAppImage.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
                ProcessBuilder(currentAppImage.absolutePath).start()
                exitProcess(0)
            } else {
                ProcessBuilder(finalFile.absolutePath).start()
                UpdateInstallResult.DownloadedTo(finalFile.absolutePath)
            }
        }
        isLinux -> {
            // Package formats (.pkg.tar.zst, .deb, .rpm) require elevated privileges; open containing folder.
            runCatching {
                ProcessBuilder("xdg-open", finalFile.parentFile.absolutePath).start()
            }
            UpdateInstallResult.DownloadedTo(finalFile.absolutePath)
        }
        else -> {
            openBrowserUrl(info.releaseUrl)
            UpdateInstallResult.OpenedReleasePage
        }
    }

    private fun resolveDownloadDir(assetName: String): File {
        val currentAppImage = System.getenv("APPIMAGE")?.takeIf { it.isNotBlank() }?.let(::File)
        if (isLinux && assetName.endsWith(".AppImage", ignoreCase = true) && currentAppImage?.parentFile?.canWrite() == true) {
            return currentAppImage.parentFile
        }
        val home = System.getProperty("user.home")?.takeIf { it.isNotBlank() }
        val downloads = home?.let { File(it, "Downloads") }
        if (downloads != null && downloads.exists() && downloads.canWrite()) {
            return downloads
        }
        val xdgCache = System.getenv("XDG_CACHE_HOME")?.takeIf { it.isNotBlank() }
        val cacheDir: Path? = when {
            xdgCache != null -> Paths.get(xdgCache, "yawave", "updates")
            home != null -> Paths.get(home, ".cache", "yawave", "updates")
            else -> null
        }
        if (cacheDir != null) {
            val created = runCatching {
                val isPosix = cacheDir.fileSystem.supportedFileAttributeViews().contains("posix")
                if (isPosix) {
                    val perms = PosixFilePermissions.fromString("rwx------")
                    Files.createDirectories(cacheDir, PosixFilePermissions.asFileAttribute(perms))
                    runCatching { Files.setPosixFilePermissions(cacheDir, perms) }
                } else {
                    Files.createDirectories(cacheDir)
                }
                cacheDir.toFile()
            }.getOrNull()
            if (created != null && created.isDirectory && created.canWrite()) {
                return created
            }
        }
        return runCatching {
            val perms = PosixFilePermissions.fromString("rwx------")
            Files.createTempDirectory("yawave-updates-", PosixFilePermissions.asFileAttribute(perms)).toFile()
        }.getOrElse {
            Files.createTempDirectory("yawave-updates-").toFile()
        }
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(UPDATE_IO_BUFFER_SIZE)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (n > 0) digest.update(buf, 0, n)
            }
        }
        val bytes = digest.digest()
        val hex = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            hex[i * 2] = HEX_CHARS[v ushr 4]
            hex[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(hex)
    }
}
