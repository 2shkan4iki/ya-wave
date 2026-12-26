package com.yawave.app.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppUpdaterTest {
    @Test
    fun comparesBetaAndStableVersionsCorrectly() {
        assertTrue(isNewerVersion("1.0.0-beta.2", "1.0.0-beta.1"))
        assertTrue(isNewerVersion("1.0.0-beta.10", "1.0.0-beta.2"))
        assertTrue(isNewerVersion("1.0.0", "1.0.0-beta.1"))
        assertTrue(isNewerVersion("v1.0.1-beta.1", "1.0.0"))
        assertTrue(isNewerVersion("1.1.0", "1.0.9"))

        assertFalse(isNewerVersion("1.0.0-beta.1", "1.0.0-beta.1"))
        assertFalse(isNewerVersion("1.0.0-beta.1", "1.0.0"))
        assertFalse(isNewerVersion("1.0.0-beta.2", "1.0.0-beta.10"))
    }

    @Test
    fun updateStateHelpersReportEligibilityAndProgress() {
        val sampleInfo = UpdateInfo(
            version = "1.0.1",
            tag = "v1.0.1",
            releaseUrl = "https://github.com/2shkan4iki/ya-wave/releases/tag/v1.0.1",
            notes = "",
            isPrerelease = false,
            asset = null,
        )

        assertTrue(UpdateUiState.Idle.canCheckNow)
        assertTrue(UpdateUiState.UpToDate.canCheckNow)
        assertTrue(UpdateUiState.Error("timeout").canCheckNow)
        assertFalse(UpdateUiState.Checking.canCheckNow)
        assertFalse(UpdateUiState.Available(sampleInfo).canCheckNow)
        assertFalse(UpdateUiState.Downloading(sampleInfo, 0.5f).canCheckNow)

        assertNull(UpdateUiState.Downloading(sampleInfo, null).progressPercent())
        assertEquals(0, UpdateUiState.Downloading(sampleInfo, -0.2f).progressPercent())
        assertEquals(46, UpdateUiState.Downloading(sampleInfo, 0.456f).progressPercent())
        assertEquals(100, UpdateUiState.Downloading(sampleInfo, 1.5f).progressPercent())

        assertFalse(UpdateUiState.Idle.shouldShowUpdateBanner(null))
        assertFalse(UpdateUiState.Checking.shouldShowUpdateBanner(null))
        assertFalse(UpdateUiState.UpToDate.shouldShowUpdateBanner(null))
        assertFalse(UpdateUiState.Error("timeout").shouldShowUpdateBanner(null))
        assertTrue(UpdateUiState.Available(sampleInfo).shouldShowUpdateBanner(null))
        assertTrue(UpdateUiState.Downloading(sampleInfo, 0.25f).shouldShowUpdateBanner(null))
        assertTrue(UpdateUiState.PermissionRequired(sampleInfo).shouldShowUpdateBanner(null))
        assertTrue(UpdateUiState.Downloaded(sampleInfo, "/tmp/app.apk").shouldShowUpdateBanner(null))
        assertFalse(UpdateUiState.Available(sampleInfo).shouldShowUpdateBanner("1.0.1"))
        assertTrue(UpdateUiState.Available(sampleInfo).shouldShowUpdateBanner("1.0.0"))
    }

    @Test
    fun sanitizeUpdateAssetNameRejectsTraversalAndAcceptsValidNames() {
        assertEquals("ya-wave-1.0.1.apk", sanitizeUpdateAssetName("ya-wave-1.0.1.apk"))
        assertEquals("YaWave_1.0.1-beta.2.AppImage", sanitizeUpdateAssetName("YaWave_1.0.1-beta.2.AppImage"))
        assertEquals("ya-wave-1.0.1.pkg.tar.zst", sanitizeUpdateAssetName("ya-wave-1.0.1.pkg.tar.zst"))

        assertNull(sanitizeUpdateAssetName(""))
        assertNull(sanitizeUpdateAssetName("."))
        assertNull(sanitizeUpdateAssetName(".."))
        assertNull(sanitizeUpdateAssetName(".hidden.apk"))
        assertNull(sanitizeUpdateAssetName("../evil.exe"))
        assertNull(sanitizeUpdateAssetName("..\\evil.exe"))
        assertNull(sanitizeUpdateAssetName("dir/app.apk"))
        assertNull(sanitizeUpdateAssetName("dir\\app.apk"))
        assertNull(sanitizeUpdateAssetName("app with space.apk"))
        assertNull(sanitizeUpdateAssetName("a".repeat(201)))
    }

    @Test
    fun isTrustedUpdateAssetUrlAllowsOnlyTrustedHttpsHosts() {
        assertTrue(isTrustedUpdateAssetUrl("https://github.com/2shkan4iki/ya-wave/releases/download/v1.0.0/app.apk"))
        assertTrue(isTrustedUpdateAssetUrl("https://objects.githubusercontent.com/github-production-release-asset/app.apk"))
        assertTrue(isTrustedUpdateAssetUrl("https://release-assets.githubusercontent.com/app.apk"))
        assertTrue(isTrustedUpdateAssetUrl("https://api.github.com/repos/2shkan4iki/ya-wave/releases/assets/1"))
        assertTrue(isTrustedUpdateAssetUrl("https://raw.githubusercontent.com/2shkan4iki/ya-wave/main/manifest.json"))

        assertFalse(isTrustedUpdateAssetUrl(""))
        assertFalse(isTrustedUpdateAssetUrl("http://github.com/2shkan4iki/ya-wave/releases/download/v1.0.0/app.apk"))
        assertFalse(isTrustedUpdateAssetUrl("https://evil.com/app.apk"))
        assertFalse(isTrustedUpdateAssetUrl("https://github.com.evil.com/app.apk"))
        assertFalse(isTrustedUpdateAssetUrl("https://user:pass@github.com/2shkan4iki/ya-wave/app.apk"))
        assertFalse(isTrustedUpdateAssetUrl("https://user@github.com/2shkan4iki/ya-wave/app.apk"))
        assertFalse(isTrustedUpdateAssetUrl("file:///tmp/app.apk"))
        assertFalse(isTrustedUpdateAssetUrl("javascript:alert(1)"))
    }

    @Test
    fun isValidSha256HexRequiresExact64HexChars() {
        assertTrue(isValidSha256Hex("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"))
        assertTrue(isValidSha256Hex("0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF"))

        assertFalse(isValidSha256Hex(""))
        assertFalse(isValidSha256Hex("0123456789abcdef"))
        assertFalse(isValidSha256Hex("0".repeat(63)))
        assertFalse(isValidSha256Hex("0".repeat(65)))
        assertFalse(isValidSha256Hex("g".repeat(64)))
        assertFalse(isValidSha256Hex(" " + "0".repeat(64)))
    }
}
