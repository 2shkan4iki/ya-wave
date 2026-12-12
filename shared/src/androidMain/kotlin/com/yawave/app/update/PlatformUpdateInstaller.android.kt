package com.yawave.app.update

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.yawave.app.AppBuildInfo
import com.yawave.app.auth.openBrowserUrl
import com.yawave.app.ui.assets.PlatformAssetStorage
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
import java.security.MessageDigest

actual object PlatformUpdateInstaller {
    actual fun preferredAssetKeys(): List<String> = listOf("android_apk")

    actual fun canDirectInstall(): Boolean = true

    actual suspend fun downloadAndInstall(
        client: HttpClient,
        info: UpdateInfo,
        onProgress: (Float?) -> Unit,
    ): UpdateInstallResult = withContext(Dispatchers.IO) {
        val ctx = PlatformAssetStorage.contextOrNull()
            ?: return@withContext UpdateInstallResult.Failed("Android context unavailable")
        val asset = info.asset ?: run {
            openBrowserUrl(info.releaseUrl)
            return@withContext UpdateInstallResult.OpenedReleasePage
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ctx.packageManager.canRequestPackageInstalls()) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${ctx.packageName}"),
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { ctx.startActivity(settingsIntent) }
            return@withContext UpdateInstallResult.PermissionRequired
        }

        val updatesDir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val tempFile = File(updatesDir, "${asset.name}.part")
        val apkFile = File(updatesDir, asset.name)

        try {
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
                FileOutputStream(tempFile).use { out ->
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

            if (asset.sha256.isNotBlank()) {
                val actualHash = sha256Hex(tempFile)
                if (!actualHash.equals(asset.sha256, ignoreCase = true)) {
                    tempFile.delete()
                    return@withContext UpdateInstallResult.Failed("SHA-256 mismatch")
                }
            }
            if (apkFile.exists()) apkFile.delete()
            if (!tempFile.renameTo(apkFile)) {
                tempFile.copyTo(apkFile, overwrite = true)
                tempFile.delete()
            }
        } catch (e: Throwable) {
            tempFile.delete()
            return@withContext UpdateInstallResult.Failed(e.message ?: "Download failed")
        }

        val apkUri = FileProvider.getUriForFile(
            ctx,
            "${ctx.packageName}.updateprovider",
            apkFile,
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return@withContext runCatching {
            ctx.startActivity(installIntent)
            UpdateInstallResult.Launched
        }.getOrElse { e ->
            UpdateInstallResult.Failed(e.message ?: "Unable to launch package installer")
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
