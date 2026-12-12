package com.yawave.app.update

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.yawave.app.auth.openBrowserUrl
import com.yawave.app.ui.assets.PlatformAssetStorage
import io.ktor.client.HttpClient
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

actual object PlatformUpdateInstaller {
    private val HEX_CHARS = "0123456789abcdef".toCharArray()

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
            if (apkFile.exists()) apkFile.delete()
            if (!tempFile.renameTo(apkFile)) {
                tempFile.copyTo(apkFile, overwrite = true)
                tempFile.delete()
            }
        } catch (e: CancellationException) {
            tempFile.delete()
            throw e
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
