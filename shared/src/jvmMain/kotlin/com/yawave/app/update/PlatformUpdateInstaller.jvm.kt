package com.yawave.app.update

import com.yawave.app.auth.openBrowserUrl
import io.ktor.client.HttpClient
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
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
        val asset = info.asset ?: run {
            openBrowserUrl(info.releaseUrl)
            return@withContext UpdateInstallResult.OpenedReleasePage
        }

        val targetDir = resolveDownloadDir(asset.name)
        targetDir.mkdirs()
        val tempFile = File(targetDir, "${asset.name}.part")
        val finalFile = File(targetDir, asset.name)

        try {
            FileOutputStream(tempFile).use { out ->
                downloadUpdateAssetStream(
                    client = client,
                    asset = asset,
                    writeChunk = { buf, len -> out.write(buf, 0, len) },
                    onProgress = onProgress,
                )
            }
            if (asset.sha256.isNotBlank()) {
                val actualHash = sha256Hex(tempFile)
                if (!actualHash.equals(asset.sha256, ignoreCase = true)) {
                    tempFile.delete()
                    return@withContext UpdateInstallResult.Failed("SHA-256 mismatch")
                }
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
            finalFile.setExecutable(true, false)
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
        val home = System.getProperty("user.home")
        val downloads = home?.let { File(it, "Downloads") }
        if (downloads != null && downloads.exists() && downloads.canWrite()) {
            return downloads
        }
        return File(System.getProperty("java.io.tmpdir"), "yawave-updates")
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
