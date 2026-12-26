package com.yawave.app.ui.shell

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.yawave.app.network.ProtectionEventKind
import com.yawave.app.ui.assets.LocalSpriteSheet
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.i18n.stringsForLang
import com.yawave.app.ui.state.AccountProtectionBannerState
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.WavePlaybackMode
import com.yawave.app.ui.state.WaveUiState
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class AccountProtectionBannerTest {

    private fun findSemanticsNodeByText(scene: ImageComposeScene, target: String): SemanticsNode? {
        fun descendants(node: SemanticsNode): Sequence<SemanticsNode> = sequence {
            yield(node)
            node.children.forEach { yieldAll(descendants(it)) }
        }
        return scene.semanticsOwners
            .asSequence()
            .flatMap { descendants(it.unmergedRootSemanticsNode) }
            .firstOrNull { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text } == target
            }
    }

    private fun collectSemanticsTexts(scene: ImageComposeScene): List<String> {
        fun descendants(node: SemanticsNode): Sequence<SemanticsNode> = sequence {
            yield(node)
            node.children.forEach { yieldAll(descendants(it)) }
        }
        return scene.semanticsOwners
            .asSequence()
            .flatMap { descendants(it.unmergedRootSemanticsNode) }
            .mapNotNull { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }
            }
            .toList()
    }

    private fun clickText(scene: ImageComposeScene, label: String) {
        val node = findSemanticsNodeByText(scene, label)
        assertTrue(node != null, "Expected semantics node for '$label'")
        val center = node.boundsInRoot.center
        scene.sendPointerEvent(PointerEventType.Press, center)
        scene.sendPointerEvent(PointerEventType.Release, center)
        scene.render()
    }

    @Test
    fun rateLimitedBannerShowsCountdownAndTriggersOfflineMode() {
        val strings = stringsForLang("ru")
        var offlineClicks = 0
        val scene = ImageComposeScene(width = 600, height = 220, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(
                    LocalSpriteSheet provides null,
                    LocalStrings provides strings,
                ) {
                    AccountProtectionBanner(
                        banner = AccountProtectionBannerState(
                            kind = ProtectionEventKind.RateLimited,
                            blockedUntilEpochMs = 55_000L,
                        ),
                        hasDownloadedTracks = false,
                        onSwitchOfflineMode = { offlineClicks++ },
                        onSwitchOfflineWave = {},
                        onOpenCaptcha = {},
                        onRetry = {},
                        nowMs = { 10_000L },
                    )
                }
            }
        }
        try {
            scene.render()
            val texts = collectSemanticsTexts(scene)
            assertTrue(strings.protectionRateLimitTitle in texts)
            assertTrue(strings.protectionRateLimitSubtitle(45L) in texts)
            clickText(scene, strings.protectionSwitchOfflineMode)
            assertEquals(1, offlineClicks)
        } finally {
            scene.close()
        }
    }

    @Test
    fun captchaBannerTriggersOpenYandexAndRetry() {
        val strings = stringsForLang("ru")
        var captchaClicks = 0
        var retryClicks = 0
        val scene = ImageComposeScene(width = 600, height = 240, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(
                    LocalSpriteSheet provides null,
                    LocalStrings provides strings,
                ) {
                    AccountProtectionBanner(
                        banner = AccountProtectionBannerState(
                            kind = ProtectionEventKind.CaptchaRequired,
                            blockedUntilEpochMs = 100_000L,
                            captchaUrl = "https://music.yandex.ru/captcha",
                        ),
                        hasDownloadedTracks = false,
                        onSwitchOfflineMode = {},
                        onSwitchOfflineWave = {},
                        onOpenCaptcha = { captchaClicks++ },
                        onRetry = { retryClicks++ },
                        nowMs = { 10_000L },
                    )
                }
            }
        }
        try {
            scene.render()
            val texts = collectSemanticsTexts(scene)
            assertTrue(strings.protectionCaptchaTitle in texts)
            assertTrue(strings.protectionCaptchaSubtitle in texts)
            clickText(scene, strings.protectionOpenYandex)
            clickText(scene, strings.protectionRetry)
            assertEquals(1, captchaClicks)
            assertEquals(1, retryClicks)
        } finally {
            scene.close()
        }
    }

    @Test
    fun accessRestrictedBannerTriggersOfflineMode() {
        val strings = stringsForLang("ru")
        var offlineClicks = 0
        val scene = ImageComposeScene(width = 600, height = 220, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(
                    LocalSpriteSheet provides null,
                    LocalStrings provides strings,
                ) {
                    AccountProtectionBanner(
                        banner = AccountProtectionBannerState(
                            kind = ProtectionEventKind.AccessRestricted,
                            blockedUntilEpochMs = 100_000L,
                        ),
                        hasDownloadedTracks = false,
                        onSwitchOfflineMode = { offlineClicks++ },
                        onSwitchOfflineWave = {},
                        onOpenCaptcha = {},
                        onRetry = {},
                        nowMs = { 10_000L },
                    )
                }
            }
        }
        try {
            scene.render()
            val texts = collectSemanticsTexts(scene)
            assertTrue(strings.protectionRestrictedTitle in texts)
            assertTrue(strings.protectionRestrictedSubtitle in texts)
            clickText(scene, strings.protectionSwitchOfflineMode)
            assertEquals(1, offlineClicks)
        } finally {
            scene.close()
        }
    }

    @Test
    fun waveShadowbanBannerShowsOfflineWaveActionOnlyWhenTracksDownloaded() {
        val strings = stringsForLang("ru")
        var waveClicks = 0
        var offlineModeClicks = 0

        val noDownloadsScene = ImageComposeScene(width = 600, height = 220, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(
                    LocalSpriteSheet provides null,
                    LocalStrings provides strings,
                ) {
                    AccountProtectionBanner(
                        banner = AccountProtectionBannerState(
                            kind = ProtectionEventKind.WaveShadowbanned,
                            blockedUntilEpochMs = 100_000L,
                        ),
                        hasDownloadedTracks = false,
                        onSwitchOfflineMode = { offlineModeClicks++ },
                        onSwitchOfflineWave = { waveClicks++ },
                        onOpenCaptcha = {},
                        onRetry = {},
                        nowMs = { 10_000L },
                    )
                }
            }
        }
        try {
            noDownloadsScene.render()
            val texts = collectSemanticsTexts(noDownloadsScene)
            assertTrue(strings.protectionWaveShadowbanTitle in texts)
            assertTrue(strings.protectionWaveShadowbanSubtitle in texts)
            assertFalse(strings.protectionSwitchOfflineWave in texts)
        } finally {
            noDownloadsScene.close()
        }

        val withDownloadsScene = ImageComposeScene(width = 600, height = 220, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(
                    LocalSpriteSheet provides null,
                    LocalStrings provides strings,
                ) {
                    AccountProtectionBanner(
                        banner = AccountProtectionBannerState(
                            kind = ProtectionEventKind.WaveShadowbanned,
                            blockedUntilEpochMs = 100_000L,
                        ),
                        hasDownloadedTracks = true,
                        onSwitchOfflineMode = { offlineModeClicks++ },
                        onSwitchOfflineWave = { waveClicks++ },
                        onOpenCaptcha = {},
                        onRetry = {},
                        nowMs = { 10_000L },
                    )
                }
            }
        }
        try {
            withDownloadsScene.render()
            clickText(withDownloadsScene, strings.protectionSwitchOfflineWave)
            assertEquals(1, waveClicks)
            assertEquals(0, offlineModeClicks)
        } finally {
            withDownloadsScene.close()
        }
    }

    @Test
    fun waveShadowbanBannerHidesInOfflineWaveWhileGlobalBannerStaysVisible() {
        val shadowbanBanner = AccountProtectionBannerState(
            kind = ProtectionEventKind.WaveShadowbanned,
            blockedUntilEpochMs = 100_000L,
        )
        val rateLimitedBanner = AccountProtectionBannerState(
            kind = ProtectionEventKind.RateLimited,
            blockedUntilEpochMs = 100_000L,
        )

        val onlineWaveShadowban = AppUiState(
            offlineMode = false,
            protectionBanner = shadowbanBanner,
            wave = WaveUiState(playbackMode = WavePlaybackMode.Online),
        )
        assertTrue(shouldShowProtectionBanner(onlineWaveShadowban))

        val offlineWaveShadowban = onlineWaveShadowban.copy(
            wave = WaveUiState(playbackMode = WavePlaybackMode.Offline),
        )
        assertFalse(shouldShowProtectionBanner(offlineWaveShadowban))

        val offlineWaveGlobalBanner = AppUiState(
            offlineMode = false,
            protectionBanner = rateLimitedBanner,
            wave = WaveUiState(playbackMode = WavePlaybackMode.Offline),
        )
        assertTrue(shouldShowProtectionBanner(offlineWaveGlobalBanner))

        val globalOfflineModeBanner = offlineWaveGlobalBanner.copy(offlineMode = true)
        assertFalse(shouldShowProtectionBanner(globalOfflineModeBanner))
    }
}
