package com.yawave.app.update

import com.yawave.app.auth.openBrowserUrl
import io.ktor.client.HttpClient

actual object PlatformUpdateInstaller {
    actual fun preferredAssetKeys(): List<String> = listOf("ios_ipa")

    // iOS sandboxing forbids apps from self-installing .ipa packages; open the GitHub Release page.
    actual fun canDirectInstall(): Boolean = false

    actual suspend fun downloadAndInstall(
        client: HttpClient,
        info: UpdateInfo,
        onProgress: (Float?) -> Unit,
    ): UpdateInstallResult {
        val targetUrl = info.releaseUrl.ifBlank { info.asset?.url.orEmpty() }
        if (targetUrl.isNotBlank()) {
            openBrowserUrl(targetUrl)
        }
        return UpdateInstallResult.OpenedReleasePage
    }
}
