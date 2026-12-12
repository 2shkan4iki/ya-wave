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
}
