package com.yawave.app.update

import com.yawave.app.AppBuildInfo
import com.yawave.app.auth.openBrowserUrl
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlin.system.exitProcess

actual object PlatformUpdateInstaller {
    private val osName: String
        get() = System.getProperty("os.name")?.lowercase().orEmpty()

    private val isWindows: Boolean
        get() = osName.contains("win")

    private val isLinux: Boolean
        get() = osName.contains("linux")

    actual fun preferredAssetKeys(): List<String> = when {
        isWindows -> listOf("windows_exe", "windows_msi")
        isLinux -> {
            val runningAppImage = !System.getenv("APPIMAGE").isNullOrBlank()
            when {
                runningAppImage -> listOf("linux_appimage", "linux_arch", "linux_deb", "linux_rpm")
                File("/etc/arch-release").exists() -> listOf("linux_arch", "linux_appimage", "linux_deb", "linux_rpm")
                File("/etc/debian_version").exists() -> listOf("linux_deb", "linux_appimage", "linux_rpm", "linux_arch")
                File("/etc/redhat-release").exists() || File("/etc/fedora-release").exists() ->
                    listOf("linux_rpm", "linux_appimage", "linux_deb", "linux_arch")
                else -> listOf("linux_appimage", "linux_deb", "linux_rpm", "linux_arch")
            }
        }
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
            downloadFile(client, asset, tempFile, onProgress)
            if (asset.sha256.isNotBlank()) {
                val actualHash = sha256Hex(tempFile)
                if (!actualHash.equals(asset.sha256, ignoreCase = true)) {
                    tempFile.delete()
                    return@withContext UpdateInstallResult.Failed("SHA-256 mismatch")
                }
            }
            Files.move(tempFile.toPath(), finalFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Throwable) {
            tempFile.delete()
            return@withContext UpdateInstallResult.Failed(e.message ?: "Download failed")
        }

        when {
            isWindows && finalFile.name.endsWith(".msi", ignoreCase = true) -> {
                ProcessBuilder("msiexec", "/i", finalFile.absolutePath).start()
                exitProcess(0)
            }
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
                // .pkg.tar.zst, .deb, .rpm require root privileges to install; open containing folder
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

    private suspend fun downloadFile(
        client: HttpClient,
        asset: UpdateAsset,
        dest: File,
        onProgress: (Float?) -> Unit,
    ) {
        client.prepareGet(asset.url) {
            header(HttpHeaders.UserAgent, "YaWave/${AppBuildInfo.VERSION_NAME}")
        }.execute { response ->
            if (!response.status.isSuccess()) {
                error("HTTP ${response.status.value}")
            }
            val total = response.contentLength() ?: asset.size.takeIf { it > 0L }
            val channel = response.bodyAsChannel()
            val buffer = ByteArray(16 * 1024)
            var downloaded = 0L
            FileOutputStream(dest).use { out ->
                while (true) {
                    val read = channel.readAvailable(buffer, 0, buffer.size)
                    if (read < 0) break
                    if (read == 0) continue
                    out.write(buffer, 0, read)
                    downloaded += read
                    if (total != null && total > 0L) {
                        onProgress((downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                    } else {
                        onProgress(null)
                    }
                }
            }
        }
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (n > 0) digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
