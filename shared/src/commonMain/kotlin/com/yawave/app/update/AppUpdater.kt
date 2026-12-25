package com.yawave.app.update

import com.yawave.app.AppBuildInfo
import com.yawave.app.auth.openBrowserUrl
import com.yawave.app.network.HttpClientFactory
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

internal const val UPDATE_IO_BUFFER_SIZE: Int = 64 * 1024

private val UPDATE_ASSET_NAME_REGEX = Regex("^[A-Za-z0-9._-]+$")
private val SHA256_HEX_REGEX = Regex("^[0-9a-fA-F]{64}$")
private val TRUSTED_UPDATE_HOSTS = setOf(
    "github.com",
    "objects.githubusercontent.com",
    "release-assets.githubusercontent.com",
    "api.github.com",
    "raw.githubusercontent.com",
)

internal fun sanitizeUpdateAssetName(rawName: String): String? {
    if (rawName.isEmpty() || rawName.length > 200) return null
    if (rawName == "." || rawName == ".." || rawName.startsWith('.')) return null
    if (rawName.contains('/') || rawName.contains('\\')) return null
    if (!UPDATE_ASSET_NAME_REGEX.matches(rawName)) return null
    return rawName
}

internal fun isTrustedUpdateAssetUrl(rawUrl: String): Boolean {
    val trimmed = rawUrl.trim()
    if (trimmed.isEmpty()) return false
    val url = runCatching { Url(trimmed) }.getOrNull() ?: return false
    return url.protocol == URLProtocol.HTTPS &&
        url.host.isNotEmpty() &&
        url.user == null &&
        url.password == null &&
        url.host.lowercase() in TRUSTED_UPDATE_HOSTS
}

internal fun isValidSha256Hex(raw: String): Boolean = SHA256_HEX_REGEX.matches(raw)

internal fun updateUserAgent(): String = "YaWave/${AppBuildInfo.VERSION_NAME}"

@Serializable
data class UpdateAsset(
    val name: String,
    val url: String,
    val size: Long = 0L,
    val sha256: String = "",
)

@Serializable
data class UpdateManifest(
    val version: String,
    val versionCode: Int = 0,
    val tag: String = "",
    val releaseUrl: String = "",
    val assets: Map<String, UpdateAsset> = emptyMap(),
)

@Serializable
private data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String = "",
    @SerialName("html_url") val htmlUrl: String = "",
    val body: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubReleaseAssetDto> = emptyList(),
)

@Serializable
private data class GitHubReleaseAssetDto(
    val name: String = "",
    @SerialName("browser_download_url") val downloadUrl: String = "",
    val size: Long = 0L,
)

data class UpdateInfo(
    val version: String,
    val tag: String,
    val releaseUrl: String,
    val notes: String,
    val isPrerelease: Boolean,
    val asset: UpdateAsset?,
)

sealed interface UpdateInstallResult {
    data object Launched : UpdateInstallResult
    data class DownloadedTo(val path: String) : UpdateInstallResult
    data object OpenedReleasePage : UpdateInstallResult
    data object PermissionRequired : UpdateInstallResult
    data class Failed(val message: String) : UpdateInstallResult
}

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data object UpToDate : UpdateUiState
    data class Available(val info: UpdateInfo) : UpdateUiState
    data class Downloading(val info: UpdateInfo, val progress: Float?) : UpdateUiState
    data class Downloaded(val info: UpdateInfo, val path: String) : UpdateUiState
    data class PermissionRequired(val info: UpdateInfo) : UpdateUiState
    data class Error(val message: String) : UpdateUiState
}

val UpdateUiState.canCheckNow: Boolean
    get() = this is UpdateUiState.Idle || this is UpdateUiState.Error || this is UpdateUiState.UpToDate

val UpdateUiState.updateInfoOrNull: UpdateInfo?
    get() = when (this) {
        is UpdateUiState.Available -> info
        is UpdateUiState.Downloading -> info
        is UpdateUiState.Downloaded -> info
        is UpdateUiState.PermissionRequired -> info
        else -> null
    }

fun UpdateUiState.shouldShowUpdateBanner(dismissedVersion: String?): Boolean {
    val info = updateInfoOrNull ?: return false
    return info.version != dismissedVersion
}

fun UpdateUiState.Downloading.progressPercent(): Int? =
    progress?.let { (it * 100f).roundToInt().coerceIn(0, 100) }

internal data class SemVer(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val prerelease: List<String>,
) : Comparable<SemVer> {
    override fun compareTo(other: SemVer): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        if (patch != other.patch) return patch.compareTo(other.patch)

        // Release > prerelease (e.g. 1.0.0 > 1.0.0-beta.1)
        if (prerelease.isEmpty() && other.prerelease.isEmpty()) return 0
        if (prerelease.isEmpty()) return 1
        if (other.prerelease.isEmpty()) return -1

        val maxLen = maxOf(prerelease.size, other.prerelease.size)
        for (i in 0 until maxLen) {
            val a = prerelease.getOrNull(i) ?: return -1
            val b = other.prerelease.getOrNull(i) ?: return 1
            if (a == b) continue
            val aInt = a.toIntOrNull()
            val bInt = b.toIntOrNull()
            return when {
                aInt != null && bInt != null -> aInt.compareTo(bInt)
                aInt != null -> -1
                bInt != null -> 1
                else -> a.compareTo(b)
            }
        }
        return 0
    }

    companion object {
        fun parse(raw: String): SemVer? {
            val cleaned = raw.trim().removePrefix("v").removePrefix("V").substringBefore('+')
            if (cleaned.isEmpty()) return null
            val corePart = cleaned.substringBefore('-')
            val prePart = cleaned.substringAfter('-', "")
            val nums = corePart.split('.').mapNotNull { it.toIntOrNull() }
            if (nums.isEmpty()) return null
            val preTokens = if (prePart.isBlank()) {
                emptyList()
            } else {
                prePart.split('.', '-').filter { it.isNotBlank() }
            }
            return SemVer(
                major = nums.getOrElse(0) { 0 },
                minor = nums.getOrElse(1) { 0 },
                patch = nums.getOrElse(2) { 0 },
                prerelease = preTokens,
            )
        }
    }
}

fun isNewerVersion(candidate: String, current: String = AppBuildInfo.VERSION_NAME): Boolean {
    val parsedCandidate = SemVer.parse(candidate)
    val parsedCurrent = SemVer.parse(current)
    if (parsedCandidate != null && parsedCurrent != null) {
        return parsedCandidate > parsedCurrent
    }
    return candidate.trim().removePrefix("v") != current.trim().removePrefix("v")
}

/**
 * Streams an update asset via Ktor with a 64 KB buffer and throttled progress callbacks
 * (emitting only when the integer percentage changes or for indeterminate downloads once).
 */
internal suspend fun downloadUpdateAssetStream(
    client: HttpClient,
    asset: UpdateAsset,
    writeChunk: (buffer: ByteArray, count: Int) -> Unit,
    onProgress: (Float?) -> Unit,
) {
    require(isTrustedUpdateAssetUrl(asset.url)) { "Untrusted update asset URL" }
    client.prepareGet(asset.url) {
        header(HttpHeaders.UserAgent, updateUserAgent())
    }.execute { response ->
        if (!response.status.isSuccess()) {
            error("HTTP ${response.status.value}")
        }
        val total = response.contentLength() ?: asset.size.takeIf { it > 0L }
        val channel = response.bodyAsChannel()
        val buffer = ByteArray(UPDATE_IO_BUFFER_SIZE)
        var downloaded = 0L
        var lastReportedPct = -1
        var indeterminateReported = false

        while (true) {
            val read = channel.readAvailable(buffer, 0, buffer.size)
            if (read < 0) break
            if (read == 0) continue

            writeChunk(buffer, read)
            downloaded += read

            if (total != null && total > 0L) {
                val fraction = (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                val pct = (fraction * 100f).roundToInt().coerceIn(0, 100)
                if (pct != lastReportedPct) {
                    lastReportedPct = pct
                    onProgress(fraction)
                }
            } else if (!indeterminateReported) {
                indeterminateReported = true
                onProgress(null)
            }
        }
    }
}

expect object PlatformUpdateInstaller {
    fun preferredAssetKeys(): List<String>
    fun canDirectInstall(): Boolean
    suspend fun downloadAndInstall(
        client: HttpClient,
        info: UpdateInfo,
        onProgress: (Float?) -> Unit,
    ): UpdateInstallResult
}

object AppUpdateManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    private val _dismissedVersion = MutableStateFlow<String?>(null)
    val dismissedVersion: StateFlow<String?> = _dismissedVersion.asStateFlow()

    private var activeJob: Job? = null

    val currentVersion: String
        get() = AppBuildInfo.VERSION_NAME

    val isBetaBuild: Boolean
        get() = AppBuildInfo.VERSION_NAME.contains("beta", ignoreCase = true) ||
            AppBuildInfo.VERSION_NAME.contains("-")

    fun dismissNotification(version: String) {
        _dismissedVersion.value = version
    }

    fun simulateUpdateAvailable(version: String = "9.9.9-test") {
        activeJob?.cancel()
        _dismissedVersion.value = null
        val cleaned = version.trim().ifEmpty { "9.9.9-test" }.removePrefix("v").removePrefix("V")
        val tag = "v$cleaned"
        _state.value = UpdateUiState.Available(
            UpdateInfo(
                version = cleaned,
                tag = tag,
                releaseUrl = releasesPageUrl(AppBuildInfo.GITHUB_REPO),
                notes = "Simulated update for testing",
                isPrerelease = cleaned.contains('-'),
                asset = null,
            ),
        )
    }

    fun checkForUpdatesIfIdle(
        client: HttpClient,
        includePrereleases: Boolean = isBetaBuild,
        repo: String = AppBuildInfo.GITHUB_REPO,
    ) {
        if (_state.value != UpdateUiState.Idle) return
        checkForUpdates(client = client, includePrereleases = includePrereleases, repo = repo)
    }

    fun checkForUpdates(
        client: HttpClient,
        includePrereleases: Boolean = isBetaBuild,
        repo: String = AppBuildInfo.GITHUB_REPO,
    ) {
        if (_state.value is UpdateUiState.Downloading) return
        activeJob?.cancel()
        activeJob = scope.launch {
            _state.value = UpdateUiState.Checking
            try {
                val info = fetchLatestUpdate(
                    client = client,
                    repo = repo,
                    includePrereleases = includePrereleases,
                )
                _state.value = if (info != null && isNewerVersion(info.version, currentVersion)) {
                    UpdateUiState.Available(info)
                } else {
                    UpdateUiState.UpToDate
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.value = UpdateUiState.Error(e.message ?: "Failed to check updates")
            }
        }
    }

    fun installUpdate(client: HttpClient, info: UpdateInfo) {
        if (_state.value is UpdateUiState.Downloading) return
        activeJob?.cancel()
        activeJob = scope.launch {
            if (!PlatformUpdateInstaller.canDirectInstall() || info.asset == null) {
                openReleasePage(info)
                return@launch
            }
            _state.value = UpdateUiState.Downloading(info, progress = null)
            try {
                val result = PlatformUpdateInstaller.downloadAndInstall(
                    client = client,
                    info = info,
                    onProgress = { progress ->
                        _state.value = UpdateUiState.Downloading(info, progress)
                    },
                )
                _state.value = when (result) {
                    UpdateInstallResult.Launched,
                    UpdateInstallResult.OpenedReleasePage,
                    -> UpdateUiState.Available(info)
                    is UpdateInstallResult.DownloadedTo -> UpdateUiState.Downloaded(info, result.path)
                    UpdateInstallResult.PermissionRequired -> UpdateUiState.PermissionRequired(info)
                    is UpdateInstallResult.Failed -> UpdateUiState.Error(result.message)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.value = UpdateUiState.Error(e.message ?: "Update failed")
            }
        }
    }

    fun openReleasePage(info: UpdateInfo? = null) {
        val url = info?.releaseUrl?.takeIf { it.isNotBlank() }
            ?: releasesPageUrl(AppBuildInfo.GITHUB_REPO)
        openBrowserUrl(url)
    }

    private fun releasesPageUrl(repo: String): String =
        "https://github.com/$repo/releases"

    private fun releaseTagUrl(repo: String, tag: String): String =
        "https://github.com/$repo/releases/tag/$tag"

    private suspend fun fetchLatestUpdate(
        client: HttpClient,
        repo: String,
        includePrereleases: Boolean,
    ): UpdateInfo? {
        // For stable builds, try the rate-limit-free direct manifest URL first.
        if (!includePrereleases) {
            val directManifest = fetchManifestFromUrl(
                client = client,
                url = "https://github.com/$repo/releases/latest/download/manifest.json",
            )
            if (directManifest != null) {
                val resolvedTag = directManifest.tag.ifBlank { "v${directManifest.version}" }
                return UpdateInfo(
                    version = directManifest.version,
                    tag = resolvedTag,
                    releaseUrl = directManifest.releaseUrl.ifBlank { releaseTagUrl(repo, resolvedTag) },
                    notes = "",
                    isPrerelease = directManifest.version.contains('-'),
                    asset = selectAsset(directManifest.assets),
                )
            }
        }

        // For beta/prerelease builds (or when no stable release exists yet), query GitHub Releases list.
        val response = client.get("https://api.github.com/repos/$repo/releases?per_page=10") {
            header(HttpHeaders.Accept, "application/vnd.github+json")
            header(HttpHeaders.UserAgent, updateUserAgent())
        }
        if (!response.status.isSuccess()) {
            error("GitHub HTTP ${response.status.value}")
        }
        val releases = HttpClientFactory.json.decodeFromString<List<GitHubReleaseDto>>(response.bodyAsText())
        val eligible = releases.filter { !it.draft && (includePrereleases || !it.prerelease) }
        val chosen = eligible.maxWithOrNull { a, b ->
            val va = SemVer.parse(a.tagName)
            val vb = SemVer.parse(b.tagName)
            when {
                va != null && vb != null -> va.compareTo(vb)
                else -> a.tagName.compareTo(b.tagName)
            }
        } ?: return null

        val manifestAsset = chosen.assets.firstOrNull { it.name == "manifest.json" }
        val manifest = manifestAsset?.let { fetchManifestFromUrl(client, it.downloadUrl) }

        val assetsMap = manifest?.assets?.takeIf { it.isNotEmpty() }
            ?: mapReleaseAssets(chosen.assets)

        val version = manifest?.version?.takeIf { it.isNotBlank() }
            ?: chosen.tagName.removePrefix("v").removePrefix("V")

        return UpdateInfo(
            version = version,
            tag = chosen.tagName,
            releaseUrl = chosen.htmlUrl.ifBlank { releaseTagUrl(repo, chosen.tagName) },
            notes = chosen.body.trim(),
            isPrerelease = chosen.prerelease || version.contains('-'),
            asset = selectAsset(assetsMap),
        )
    }

    private suspend fun fetchManifestFromUrl(client: HttpClient, url: String): UpdateManifest? =
        try {
            val response = client.get(url) {
                header(HttpHeaders.UserAgent, updateUserAgent())
            }
            if (!response.status.isSuccess()) {
                null
            } else {
                HttpClientFactory.json.decodeFromString<UpdateManifest>(response.bodyAsText())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }

    private fun selectAsset(assets: Map<String, UpdateAsset>): UpdateAsset? =
        PlatformUpdateInstaller.preferredAssetKeys().firstNotNullOfOrNull { assets[it] }

    private fun mapReleaseAssets(assets: List<GitHubReleaseAssetDto>): Map<String, UpdateAsset> {
        val result = LinkedHashMap<String, UpdateAsset>()
        for (item in assets) {
            val key = assetKeyForFilename(item.name) ?: continue
            result[key] = UpdateAsset(
                name = item.name,
                url = item.downloadUrl,
                size = item.size,
            )
        }
        return result
    }

    private fun assetKeyForFilename(name: String): String? = when {
        name.endsWith(".apk") -> "android_apk"
        name.endsWith(".ipa") -> "ios_ipa"
        name.endsWith(".msi") -> "windows_msi"
        name.endsWith(".exe") -> "windows_exe"
        name.endsWith(".AppImage") -> "linux_appimage"
        name.endsWith(".pkg.tar.zst") -> "linux_arch"
        name.endsWith(".deb") -> "linux_deb"
        name.endsWith(".rpm") -> "linux_rpm"
        else -> null
    }
}
