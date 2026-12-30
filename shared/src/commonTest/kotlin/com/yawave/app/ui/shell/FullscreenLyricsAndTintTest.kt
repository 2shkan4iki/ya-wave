package com.yawave.app.ui.shell

import androidx.compose.ui.graphics.Color
import com.yawave.app.network.JsonParsers
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Lyrics
import com.yawave.app.network.model.SyncLine
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.CloudSyncConnectionState
import com.yawave.app.ui.state.CloudSyncDeviceUi
import com.yawave.app.ui.state.CloudSyncUiState
import com.yawave.app.ui.state.PlayerSidePanel
import com.yawave.app.network.ynison.YnisonDeviceType
import com.yawave.app.ui.theme.RgbColor
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class FullscreenLyricsAndTintTest {

    @Test
    fun emptyLinesReturnsInactiveState() {
        val st = computeLyricsSyncState(emptyList(), 12.5f)
        assertEquals(LyricsPhase.Active, st.phase)
        assertEquals(-1, st.activeIndex)
        assertEquals(-1, st.targetIndex)
        assertEquals(0, st.countdownSec)
    }

    @Test
    fun waitingAndCountdownPhasesBeforeFirstLine() {
        val lines = listOf(
            SyncLine(from = 10f, to = 15f, text = "First"),
            SyncLine(from = 15f, to = 20f, text = "Second"),
        )
        // More than 3 seconds before first line -> Waiting
        val waiting = computeLyricsSyncState(lines, 4f)
        assertEquals(LyricsPhase.Waiting, waiting.phase)
        assertEquals(-1, waiting.activeIndex)

        // Within 3 seconds -> Countdown 3, 2, 1
        val cd3 = computeLyricsSyncState(lines, 7.2f)
        assertEquals(LyricsPhase.Countdown, cd3.phase)
        assertEquals(3, cd3.countdownSec)

        val cd2 = computeLyricsSyncState(lines, 8.5f)
        assertEquals(LyricsPhase.Countdown, cd2.phase)
        assertEquals(2, cd2.countdownSec)

        val cd1 = computeLyricsSyncState(lines, 9.8f)
        assertEquals(LyricsPhase.Countdown, cd1.phase)
        assertEquals(1, cd1.countdownSec)
    }

    @Test
    fun exactBoundaryAdvancesToNextLine() {
        val lines = listOf(
            SyncLine(from = 10f, to = 15f, text = "First"),
            SyncLine(from = 15f, to = 20f, text = "Second"),
            SyncLine(from = 20f, to = null, text = "Third"),
        )
        val atStart = computeLyricsSyncState(lines, 10f)
        assertEquals(LyricsPhase.Active, atStart.phase)
        assertEquals(0, atStart.activeIndex)
        assertEquals(0, atStart.targetIndex)

        // Exact boundary 15f must advance to line 1, not stick on line 0
        val atBoundary = computeLyricsSyncState(lines, 15f)
        assertEquals(LyricsPhase.Active, atBoundary.phase)
        assertEquals(1, atBoundary.activeIndex)
        assertEquals(1, atBoundary.targetIndex)

        // Last line with null `to` stays active indefinitely
        val atEnd = computeLyricsSyncState(lines, 99f)
        assertEquals(LyricsPhase.Active, atEnd.phase)
        assertEquals(2, atEnd.activeIndex)
        assertEquals(2, atEnd.targetIndex)
    }

    @Test
    fun gapBetweenLinesKeepsTargetAnchored() {
        val lines = listOf(
            SyncLine(from = 5f, to = 10f, text = "Verse 1"),
            SyncLine(from = 18f, to = 25f, text = "Verse 2"),
        )
        val inGap = computeLyricsSyncState(lines, 14f)
        assertEquals(LyricsPhase.Active, inGap.phase)
        assertEquals(-1, inGap.activeIndex)
        assertEquals(0, inGap.targetIndex)

        val finished = computeLyricsSyncState(lines, 26f)
        assertEquals(LyricsPhase.Finished, finished.phase)
        assertEquals(-1, finished.activeIndex)
        assertEquals(1, finished.targetIndex)
    }

    @Test
    fun linesWithoutEndTimestampsTrackLatestStartedLine() {
        val lines = listOf(
            SyncLine(from = 0f, to = null, text = "Line 0"),
            SyncLine(from = 4f, to = null, text = "Line 1"),
            SyncLine(from = 8f, to = null, text = "Line 2"),
        )
        assertEquals(0, computeLyricsSyncState(lines, 0f).activeIndex)
        assertEquals(1, computeLyricsSyncState(lines, 5.5f).activeIndex)
        assertEquals(2, computeLyricsSyncState(lines, 12f).activeIndex)
    }

    @Test
    fun fullscreenTintColorHandlesNullAndBrightCovers() {
        val fallback = Color(0xFF23262A)
        assertEquals(fallback, fullscreenTintColor(null, fallback))

        val cyanTint = fullscreenTintColor(RgbColor(0x9E, 0xF2, 0xF2), fallback)
        assertTrue(cyanTint.alpha == 1f)
        // Cyan cover should keep blue/green > red and stay moderately dark for white text contrast
        assertTrue(cyanTint.green > cyanTint.red)
        assertTrue(cyanTint.blue > cyanTint.red)
        assertTrue(cyanTint.red in 0.15f..0.45f)
        assertTrue(cyanTint.green in 0.25f..0.55f)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun fullscreenAndSidePanelTogglingResetsOnClose() = runTest {
        val client = HttpClient(MockEngine {
            respond(
                content = """{"result":{}}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        })
        val store = AppStore(api = YaMusicApi(client = client), scope = backgroundScope)

        try {
            // Opening Queue while fullscreen is closed opens fullscreen with Queue panel
            store.toggleSidePanel(PlayerSidePanel.Queue)
            assertTrue(store.state.value.player.fullscreenOpen)
            assertEquals(PlayerSidePanel.Queue, store.state.value.player.sidePanel)

            // Closing fullscreen resets sidePanel to None
            store.setFullscreen(false)
            assertFalse(store.state.value.player.fullscreenOpen)
            assertEquals(PlayerSidePanel.None, store.state.value.player.sidePanel)

            // Opening Queue again while closed must re-open fullscreen with Queue (not toggle to None)
            store.toggleSidePanel(PlayerSidePanel.Queue)
            assertTrue(store.state.value.player.fullscreenOpen)
            assertEquals(PlayerSidePanel.Queue, store.state.value.player.sidePanel)

            // Toggling Queue while already open closes only the side panel, keeps fullscreen open
            store.toggleSidePanel(PlayerSidePanel.Queue)
            assertTrue(store.state.value.player.fullscreenOpen)
            assertEquals(PlayerSidePanel.None, store.state.value.player.sidePanel)

            // Switching to Lyrics opens Lyrics panel
            store.toggleSidePanel(PlayerSidePanel.Lyrics)
            assertTrue(store.state.value.player.fullscreenOpen)
            assertEquals(PlayerSidePanel.Lyrics, store.state.value.player.sidePanel)

            // Navigating to another route (e.g. from TrackDropdownMenu inside FullscreenPlayer) closes fullscreen
            store.navigate(AppRoute.Artist("42"))
            assertFalse(store.state.value.player.fullscreenOpen)
            assertEquals(PlayerSidePanel.None, store.state.value.player.sidePanel)
            assertEquals(AppRoute.Artist("42"), store.state.value.route)
            runCurrent()
        } finally {
            store.release()
            client.close()
        }
    }

    @Test
    fun parsedLrcWithInstrumentalBreakAdvancesCleanly() {
        val lrc = JsonParsers.parseLrc("[00:04.64] Uh, check\n[00:05.99] \n[01:15.26] Are you listening?\n[01:20.00]")
        assertEquals(3, lrc.size)
        assertEquals("", lrc[1].text)

        val first = computeLyricsSyncState(lrc, 5.0f)
        assertEquals(0, first.activeIndex)

        val duringBreak = computeLyricsSyncState(lrc, 30.0f)
        assertEquals(LyricsPhase.Active, duringBreak.phase)
        assertEquals(1, duringBreak.activeIndex)

        val afterBreak = computeLyricsSyncState(lrc, 76.0f)
        assertEquals(2, afterBreak.activeIndex)

        val finished = computeLyricsSyncState(lrc, 81.0f)
        assertEquals(LyricsPhase.Finished, finished.phase)
    }

    @Test
    fun mobileTopBarDarkContentAdaptsToLuminanceScrollAndOverlays() {
        val heroHeightPx = 600f

        // Light cover visible at top in narrow mode -> dark icons
        assertTrue(
            resolveMobileTopBarDarkContent(
                narrow = true,
                hasHeroCover = true,
                mobileHeroAlpha = 1f,
                sidePanel = PlayerSidePanel.None,
                lyricsFullscreen = false,
                topLuminance = 0.85f,
                scrollY = 0f,
                heroHeightPx = heroHeightPx,
            ),
        )

        // Dark cover -> white icons
        assertFalse(
            resolveMobileTopBarDarkContent(
                narrow = true,
                hasHeroCover = true,
                mobileHeroAlpha = 1f,
                sidePanel = PlayerSidePanel.None,
                lyricsFullscreen = false,
                topLuminance = 0.20f,
                scrollY = 0f,
                heroHeightPx = heroHeightPx,
            ),
        )

        // Scrolled past 45% of hero onto dark backdrop -> white icons
        assertFalse(
            resolveMobileTopBarDarkContent(
                narrow = true,
                hasHeroCover = true,
                mobileHeroAlpha = 1f,
                sidePanel = PlayerSidePanel.None,
                lyricsFullscreen = false,
                topLuminance = 0.90f,
                scrollY = heroHeightPx * 0.50f,
                heroHeightPx = heroHeightPx,
            ),
        )

        // Queue open -> white icons
        assertFalse(
            resolveMobileTopBarDarkContent(
                narrow = true,
                hasHeroCover = true,
                mobileHeroAlpha = 1f,
                sidePanel = PlayerSidePanel.Queue,
                lyricsFullscreen = false,
                topLuminance = 0.90f,
                scrollY = 0f,
                heroHeightPx = heroHeightPx,
            ),
        )

        // Fullscreen lyrics open -> white icons
        assertFalse(
            resolveMobileTopBarDarkContent(
                narrow = true,
                hasHeroCover = true,
                mobileHeroAlpha = 1f,
                sidePanel = PlayerSidePanel.Lyrics,
                lyricsFullscreen = true,
                topLuminance = 0.90f,
                scrollY = 0f,
                heroHeightPx = heroHeightPx,
            ),
        )

        // Coverless -> white icons
        assertFalse(
            resolveMobileTopBarDarkContent(
                narrow = true,
                hasHeroCover = false,
                mobileHeroAlpha = 1f,
                sidePanel = PlayerSidePanel.None,
                lyricsFullscreen = false,
                topLuminance = 0.90f,
                scrollY = 0f,
                heroHeightPx = heroHeightPx,
            ),
        )
    }

    @Test
    fun mobileAuraMaskCenterAndIntensityTransitionSmoothlyAcrossScrollAndOverlays() {
        val heroHeightPx = 500f
        val containerHeightPx = 900f

        // At scroll=0 with 3:4 cover covering top ~55% of screen:
        val (start0, end0) = computeMobileAuraVerticalMaskPx(
            hasHeroCover = true,
            mobileHeroAlpha = 1f,
            scrollY = 0f,
            heroHeightPx = heroHeightPx,
        )
        assertEquals(heroHeightPx * 0.46f, start0, 0.5f)
        assertEquals(heroHeightPx * 0.96f, end0, 0.5f)

        val centerY0 = computeMobileAuraCenterYFraction(
            hasHeroCover = true,
            mobileHeroAlpha = 1f,
            scrollY = 0f,
            heroHeightPx = heroHeightPx,
            containerHeightPx = containerHeightPx,
        )
        assertTrue(centerY0 in 0.70f..0.77f, "Expected aura centered behind controls (~0.73), got $centerY0")

        val intensity0 = computeMobileAuraIntensity(
            hasHeroCover = true,
            mobileHeroAlpha = 1f,
            scrollY = 0f,
            heroHeightPx = heroHeightPx,
        )
        assertEquals(0.76f, intensity0, 0.01f)

        // Mid-transition (e.g. opening Queue with mobileHeroAlpha = 0.5f) scales mask upward smoothly:
        val (startHalf, endHalf) = computeMobileAuraVerticalMaskPx(
            hasHeroCover = true,
            mobileHeroAlpha = 0.5f,
            scrollY = 0f,
            heroHeightPx = heroHeightPx,
        )
        assertEquals(start0 * 0.5f, startHalf, 0.5f)
        assertEquals(end0 * 0.5f, endHalf, 0.5f)

        // Scrolled completely past hero -> unmasked full screen, centerY=0.50, full intensity=0.86:
        val (startScrolled, endScrolled) = computeMobileAuraVerticalMaskPx(
            hasHeroCover = true,
            mobileHeroAlpha = 1f,
            scrollY = heroHeightPx,
            heroHeightPx = heroHeightPx,
        )
        assertEquals(0f, startScrolled)
        assertEquals(0f, endScrolled)
        assertEquals(
            0.50f,
            computeMobileAuraCenterYFraction(true, 1f, heroHeightPx, heroHeightPx, containerHeightPx),
            0.001f,
        )
        assertEquals(0.86f, computeMobileAuraIntensity(true, 1f, heroHeightPx, heroHeightPx), 0.001f)

        // Coverless -> unmasked full screen, centerY=0.50, full intensity=0.86:
        assertEquals(0f to 0f, computeMobileAuraVerticalMaskPx(false, 1f, 0f, heroHeightPx))
        assertEquals(
            0.50f,
            computeMobileAuraCenterYFraction(false, 1f, 0f, heroHeightPx, containerHeightPx),
            0.001f,
        )
        assertEquals(0.86f, computeMobileAuraIntensity(false, 1f, 0f, heroHeightPx), 0.001f)
    }

    @Test
    fun mobileAuraAccountsForLoweredHeroTopOffset() {
        val heroHeightPx = 400f
        val heroTopOffsetPx = 110f
        val containerHeightPx = 900f

        val (start0, end0) = computeMobileAuraVerticalMaskPx(
            hasHeroCover = true,
            mobileHeroAlpha = 1f,
            scrollY = 0f,
            heroHeightPx = heroHeightPx,
            heroTopOffsetPx = heroTopOffsetPx,
        )
        assertEquals(heroTopOffsetPx + heroHeightPx * 0.46f, start0, 0.5f)
        assertEquals(heroTopOffsetPx + heroHeightPx * 0.96f, end0, 0.5f)

        // Scrolled completely past lowered hero (scrollY = heroTopOffsetPx + heroHeightPx)
        val totalSpan = heroTopOffsetPx + heroHeightPx
        assertEquals(
            0f to 0f,
            computeMobileAuraVerticalMaskPx(true, 1f, totalSpan, heroHeightPx, heroTopOffsetPx),
        )
        assertEquals(
            0.50f,
            computeMobileAuraCenterYFraction(true, 1f, totalSpan, heroHeightPx, containerHeightPx, heroTopOffsetPx),
            0.001f,
        )
        assertEquals(
            0.86f,
            computeMobileAuraIntensity(true, 1f, totalSpan, heroHeightPx, heroTopOffsetPx),
            0.001f,
        )
    }

    @Test
    fun mobileLyricsBlurAndHeroBackdropRetention() {
        assertEquals(0.90f, MOBILE_HERO_ASPECT_RATIO)
        assertEquals(0f, resolveMobileLyricsCoverBlurDp(lyricsOpen = false))
        assertEquals(MOBILE_LYRICS_COVER_BLUR_DP, resolveMobileLyricsCoverBlurDp(lyricsOpen = true))

        // Hero cover stays mounted for None and Lyrics (both inline and fullscreen), hides for Queue
        assertTrue(shouldKeepMobileHeroBackdrop(narrow = true, hasHeroCover = true, sidePanel = PlayerSidePanel.None))
        assertTrue(shouldKeepMobileHeroBackdrop(narrow = true, hasHeroCover = true, sidePanel = PlayerSidePanel.Lyrics))
        assertFalse(shouldKeepMobileHeroBackdrop(narrow = true, hasHeroCover = true, sidePanel = PlayerSidePanel.Queue))
        assertFalse(shouldKeepMobileHeroBackdrop(narrow = true, hasHeroCover = false, sidePanel = PlayerSidePanel.Lyrics))
        assertFalse(shouldKeepMobileHeroBackdrop(narrow = false, hasHeroCover = true, sidePanel = PlayerSidePanel.Lyrics))
    }

    @Test
    fun desktopFullscreenSyncButtonVisibilityFollowsRemoteAndPopupState() {
        val localState = CloudSyncUiState()
        assertFalse(shouldShowDesktopFullscreenSyncButton(localState, showDevicesPopup = false))
        assertTrue(shouldShowDesktopFullscreenSyncButton(localState, showDevicesPopup = true))

        val remoteDevice = CloudSyncDeviceUi(
            id = "phone-1",
            title = "iPhone",
            type = YnisonDeviceType.IOS,
            appName = "YaWave",
            isActive = true,
            isSelf = false,
            isOffline = false,
            volume = 0.8f,
            canBePlayer = true,
            canBeVolumeControlled = true,
        )
        val remoteControlling = CloudSyncUiState(
            enabled = true,
            connectionState = CloudSyncConnectionState.Connected,
            activeDevice = remoteDevice,
        )
        assertTrue(shouldShowDesktopFullscreenSyncButton(remoteControlling, showDevicesPopup = false))

        val v1Incompatible = CloudSyncUiState(v1IncompatibleActiveDevice = true)
        assertTrue(shouldShowDesktopFullscreenSyncButton(v1Incompatible, showDevicesPopup = false))

        val selfDevice = CloudSyncDeviceUi(
            id = "desktop-self",
            title = "Linux Desktop",
            type = YnisonDeviceType.WEB,
            appName = "YaWave",
            isActive = true,
            isSelf = true,
            isOffline = false,
            volume = 1f,
            canBePlayer = true,
            canBeVolumeControlled = true,
        )
        val simultaneousOnSelf = CloudSyncUiState(
            enabled = true,
            connectionState = CloudSyncConnectionState.Connected,
            activeDevice = selfDevice,
            simultaneousPlaybackEnabled = true,
        )
        assertFalse(shouldShowDesktopFullscreenSyncButton(simultaneousOnSelf, showDevicesPopup = false))
        assertTrue(shouldShowDesktopFullscreenSyncButton(simultaneousOnSelf, showDevicesPopup = true))
    }

    @Test
    fun mobileFullscreenHeroMetricsFitWaveBannerAcrossViewportHeights() {
        data class ViewportCase(
            val label: String,
            val widthDp: Float,
            val heightDp: Float,
            val topInsetDp: Float,
            val bottomInsetDp: Float,
        )

        val cases = listOf(
            ViewportCase("short-667", widthDp = 375f, heightDp = 667f, topInsetDp = 20f, bottomInsetDp = 0f),
            ViewportCase("medium-844", widthDp = 390f, heightDp = 844f, topInsetDp = 47f, bottomInsetDp = 34f),
            ViewportCase("tall-932", widthDp = 430f, heightDp = 932f, topInsetDp = 59f, bottomInsetDp = 34f),
        )

        val topBarDp = MOBILE_PLAYER_TOP_BAR_HEIGHT.value
        val results = cases.map { c ->
            val headerReservedDp = c.topInsetDp + topBarDp
            val heroTopOffsetDp = c.topInsetDp + 40f
            val metrics = computeMobileFullscreenHeroMetrics(
                viewportWidthDp = c.widthDp,
                viewportHeightDp = c.heightDp,
                headerReservedDp = headerReservedDp,
                bottomInsetDp = c.bottomInsetDp,
                heroTopOffsetDp = heroTopOffsetDp,
            )
            // Hero spacer stays within sensible bounds
            assertTrue(
                metrics.heroSpacerDp in MOBILE_HERO_MIN_SPACER_DP..(c.widthDp * MOBILE_HERO_MAX_WIDTH_RATIO),
                "${c.label}: unexpected heroSpacerDp=${metrics.heroSpacerDp}",
            )
            // First screen ends cleanly after TrackWaveBannerCard + 14dp breathing gap above bottomInset
            val firstScreenBottomDp = headerReservedDp + metrics.heroSpacerDp + MOBILE_FIXED_BELOW_HERO_DP
            val visibleFoldDp = c.heightDp - c.bottomInsetDp
            assertEquals(visibleFoldDp, firstScreenBottomDp, 0.5f, "${c.label}: first screen should fit wave banner")
            // Artist card starts 22dp after TrackWaveBannerCard (i.e. +8dp past visibleFoldDp -> below the fold)
            val artistCardTopDp = firstScreenBottomDp - 14f + 22f
            assertTrue(
                artistCardTopDp > visibleFoldDp,
                "${c.label}: artist card ($artistCardTopDp) must stay below fold ($visibleFoldDp)",
            )
            assertTrue(
                metrics.heroBackdropHeightDp >= MOBILE_HERO_BACKDROP_MIN_HEIGHT_DP,
                "${c.label}: heroBackdropHeightDp too small",
            )
            assertTrue(
                metrics.inlineLyricsHeightDp >= 220f,
                "${c.label}: inlineLyricsHeightDp too small",
            )
            metrics
        }

        // Larger viewports allocate more hero space and backdrop height
        assertTrue(results[1].heroSpacerDp > results[0].heroSpacerDp)
        assertTrue(results[2].heroSpacerDp > results[1].heroSpacerDp)
        assertTrue(results[1].heroBackdropHeightDp > results[0].heroBackdropHeightDp)
        assertTrue(results[2].heroBackdropHeightDp > results[1].heroBackdropHeightDp)
    }

    @Test
    fun hasAvailableLyricsContentAndEffectiveVisibilityHandleEmptyAndPopulatedLyrics() {
        assertFalse(hasAvailableLyricsContent(null))
        assertFalse(hasAvailableLyricsContent(Lyrics()))
        assertFalse(hasAvailableLyricsContent(Lyrics(text = listOf("", "   "))))
        assertFalse(hasAvailableLyricsContent(Lyrics(synced = listOf(SyncLine(0f, 5f, "  ")))))
        assertFalse(hasAvailableLyricsContent(Lyrics(synced = listOf(SyncLine(0f, 5f, "...")))))
        assertFalse(hasAvailableLyricsContent(Lyrics(synced = listOf(SyncLine(0f, 5f, "…")))))
        assertFalse(hasAvailableLyricsContent(Lyrics(synced = listOf(SyncLine(0f, 5f, ". . .")))))
        assertFalse(hasAvailableLyricsContent(Lyrics(synced = listOf(SyncLine(0f, 5f, "---")))))
        assertFalse(hasAvailableLyricsContent(Lyrics(text = listOf("...", "…", ". . .", "---"))))

        val lyricsWithBreak = Lyrics(
            synced = listOf(
                SyncLine(0f, 5f, "..."),
                SyncLine(5f, 10f, "Real verse line"),
                SyncLine(10f, 15f, "…"),
            ),
        )
        assertTrue(hasAvailableLyricsContent(lyricsWithBreak))
        assertTrue(hasSyncedLyrics(lyricsWithBreak))

        val syncedLyrics = Lyrics(synced = listOf(SyncLine(0f, 5f, "Hello world")))
        val plainLyrics = Lyrics(text = listOf("Plain line"))
        assertTrue(hasAvailableLyricsContent(syncedLyrics))
        assertTrue(hasAvailableLyricsContent(plainLyrics))

        // Effective visibility requires both Lyrics sidePanel and non-empty lyrics content
        assertFalse(isLyricsViewEffectivelyVisible(PlayerSidePanel.None, syncedLyrics))
        assertFalse(isLyricsViewEffectivelyVisible(PlayerSidePanel.Queue, syncedLyrics))
        assertFalse(isLyricsViewEffectivelyVisible(PlayerSidePanel.Lyrics, null))
        assertFalse(isLyricsViewEffectivelyVisible(PlayerSidePanel.Lyrics, Lyrics(text = listOf("   "))))
        assertTrue(isLyricsViewEffectivelyVisible(PlayerSidePanel.Lyrics, syncedLyrics))
        assertTrue(isLyricsViewEffectivelyVisible(PlayerSidePanel.Lyrics, plainLyrics))
    }

    @Test
    fun resolveMobileLyricsDisplayModeHidesWhenTrackHasNoLyricsAndShowsWhenAvailable() {
        // Without lyrics, always Hidden even if Lyrics panel & fullscreen are toggled on
        assertEquals(
            MobileLyricsDisplayMode.Hidden,
            resolveMobileLyricsDisplayMode(PlayerSidePanel.Lyrics, lyricsFullscreen = false, hasLyrics = false),
        )
        assertEquals(
            MobileLyricsDisplayMode.Hidden,
            resolveMobileLyricsDisplayMode(PlayerSidePanel.Lyrics, lyricsFullscreen = true, hasLyrics = false),
        )

        // When track has lyrics, inline / fullscreen modes activate automatically
        assertEquals(
            MobileLyricsDisplayMode.InlineInCover,
            resolveMobileLyricsDisplayMode(PlayerSidePanel.Lyrics, lyricsFullscreen = false, hasLyrics = true),
        )
        assertEquals(
            MobileLyricsDisplayMode.Fullscreen,
            resolveMobileLyricsDisplayMode(PlayerSidePanel.Lyrics, lyricsFullscreen = true, hasLyrics = true),
        )

        // Non-Lyrics sidePanel remains Hidden even when lyrics exist
        assertEquals(
            MobileLyricsDisplayMode.Hidden,
            resolveMobileLyricsDisplayMode(PlayerSidePanel.None, lyricsFullscreen = true, hasLyrics = true),
        )
        assertEquals(
            MobileLyricsDisplayMode.Hidden,
            resolveMobileLyricsDisplayMode(PlayerSidePanel.Queue, lyricsFullscreen = false, hasLyrics = true),
        )
    }

    @Test
    fun fullscreenSpinButtonLiftCurvesSmoothlyAndHandlesOvershoot() {
        assertEquals(0f, computeFullscreenSpinButtonLift(0f), 1e-4f)
        assertEquals(1f, computeFullscreenSpinButtonLift(0.5f), 1e-4f)
        assertEquals(0f, computeFullscreenSpinButtonLift(1f), 1e-4f)
        assertEquals(0f, computeFullscreenSpinButtonLift(1.08f), 1e-4f)
        assertEquals(0f, computeFullscreenSpinButtonLift(-0.1f), 1e-4f)
        assertTrue(computeFullscreenSpinButtonLift(0.25f) in 0.65f..0.75f)
    }

    @Test
    fun fullscreenSpinControlsTransformRespectsAttachedVsDetachedMode() {
        val attachedMid = computeFullscreenSpinControlsTransform(
            progress = 0.35f,
            direction = MiniPlayerCoverSpinDirection.Left,
            attachedControls = true,
            coverScale = 1.04f,
        )
        val expectedFrame = evaluateMiniPlayerCoverSpin(0.35f, MiniPlayerCoverSpinDirection.Left)
        assertEquals(expectedFrame.rotationYDeg, attachedMid.rotationYDeg, 1e-4f)
        assertEquals(1.04f * expectedFrame.scale, attachedMid.scaleX, 1e-4f)
        assertEquals(1.04f * expectedFrame.scale, attachedMid.scaleY, 1e-4f)
        assertEquals(0f, attachedMid.translationYDp, 1e-4f)
        assertTrue(attachedMid.rotationYDeg != 0f)

        val detachedMid = computeFullscreenSpinControlsTransform(
            progress = 0.5f,
            direction = MiniPlayerCoverSpinDirection.Right,
            attachedControls = false,
            coverScale = 1.04f,
        )
        assertEquals(0f, detachedMid.rotationYDeg, 1e-4f)
        assertEquals(1.07f, detachedMid.scaleX, 1e-4f)
        assertEquals(1.07f, detachedMid.scaleY, 1e-4f)
        assertEquals(-12f, detachedMid.translationYDp, 1e-4f)
    }

    @Test
    fun evaluateMobileCoverCarouselSlotRevealsAdjacentCoversOnSwipe() {
        val restCurrent = evaluateMobileCoverCarouselSlot(0, 0f, 400f)
        assertTrue(restCurrent.visible)
        assertEquals(0f, restCurrent.translationXPx, 1e-4f)
        assertEquals(1f, restCurrent.scale, 1e-4f)
        assertEquals(0f, restCurrent.rotationYDeg, 1e-4f)
        assertEquals(1f, restCurrent.alpha, 1e-4f)

        val restNext = evaluateMobileCoverCarouselSlot(+1, 0f, 400f)
        val restPrev = evaluateMobileCoverCarouselSlot(-1, 0f, 400f)
        assertFalse(restNext.visible)
        assertFalse(restPrev.visible)

        // Dragging left reveals next cover (+1)
        val dragLeftCurr = evaluateMobileCoverCarouselSlot(0, -200f, 400f)
        val dragLeftNext = evaluateMobileCoverCarouselSlot(+1, -200f, 400f)
        val dragLeftPrev = evaluateMobileCoverCarouselSlot(-1, -200f, 400f)
        assertTrue(dragLeftCurr.visible)
        assertEquals(-200f, dragLeftCurr.translationXPx, 1e-4f)
        assertTrue(dragLeftCurr.scale < 1f)
        assertTrue(dragLeftNext.visible)
        assertEquals(200f, dragLeftNext.translationXPx, 1e-4f)
        assertTrue(dragLeftNext.alpha > 0.5f)
        assertFalse(dragLeftPrev.visible)

        // Dragging right reveals prev cover (-1)
        val dragRightPrev = evaluateMobileCoverCarouselSlot(-1, 200f, 400f)
        val dragRightNext = evaluateMobileCoverCarouselSlot(+1, 200f, 400f)
        assertTrue(dragRightPrev.visible)
        assertEquals(-200f, dragRightPrev.translationXPx, 1e-4f)
        assertTrue(dragRightPrev.alpha > 0.5f)
        assertFalse(dragRightNext.visible)
    }

    @Test
    fun computeQueueEdgeBlurFactorsGatesTopAndBottomBlurByScrollState() {
        // At scroll top, top blur is 0; if more items exist below, bottom blur is 1
        val atTop = computeQueueEdgeBlurFactors(
            firstVisibleItemIndex = 0,
            firstVisibleItemScrollOffset = 0,
            canScrollForward = true,
            lastVisibleItemIndex = 4,
            lastVisibleItemBottomOverflowPx = 20,
            totalItemsCount = 10,
            topFadePx = 40f,
            bottomFadePx = 40f,
        )
        assertEquals(0f, atTop.first, 1e-4f)
        assertEquals(1f, atTop.second, 1e-4f)

        // Partially scrolled down from top -> partial top blur
        val scrolledMid = computeQueueEdgeBlurFactors(
            firstVisibleItemIndex = 0,
            firstVisibleItemScrollOffset = 20,
            canScrollForward = true,
            lastVisibleItemIndex = 5,
            lastVisibleItemBottomOverflowPx = 10,
            totalItemsCount = 10,
            topFadePx = 40f,
            bottomFadePx = 40f,
        )
        assertEquals(0.5f, scrolledMid.first, 1e-4f)
        assertEquals(1f, scrolledMid.second, 1e-4f)

        // Past first item and at very bottom -> full top blur, zero bottom blur
        val atBottom = computeQueueEdgeBlurFactors(
            firstVisibleItemIndex = 3,
            firstVisibleItemScrollOffset = 0,
            canScrollForward = false,
            lastVisibleItemIndex = 9,
            lastVisibleItemBottomOverflowPx = 0,
            totalItemsCount = 10,
            topFadePx = 40f,
            bottomFadePx = 40f,
        )
        assertEquals(1f, atBottom.first, 1e-4f)
        assertEquals(0f, atBottom.second, 1e-4f)

        // Last item partially overflowing bottom -> proportional bottom blur
        val nearBottom = computeQueueEdgeBlurFactors(
            firstVisibleItemIndex = 2,
            firstVisibleItemScrollOffset = 0,
            canScrollForward = true,
            lastVisibleItemIndex = 9,
            lastVisibleItemBottomOverflowPx = 16,
            totalItemsCount = 10,
            topFadePx = 40f,
            bottomFadePx = 32f,
        )
        assertEquals(1f, nearBottom.first, 1e-4f)
        assertEquals(0.5f, nearBottom.second, 1e-4f)
    }

    @Test
    fun computeMobileHeroSwipeCornerRadiusDpRampsSmoothlyAndRestoresAtRest() {
        assertEquals(0f, computeMobileHeroSwipeCornerRadiusDp(0f, 400f), 1e-4f)
        assertEquals(0f, computeMobileHeroSwipeCornerRadiusDp(0.4f, 400f), 1e-4f)
        assertEquals(0f, computeMobileHeroSwipeCornerRadiusDp(-0.5f, 400f), 1e-4f)

        // Halfway through 25% ramp (50px of 400px -> 12dp)
        assertEquals(12f, computeMobileHeroSwipeCornerRadiusDp(-50f, 400f), 0.1f)
        assertEquals(12f, computeMobileHeroSwipeCornerRadiusDp(50f, 400f), 0.1f)

        // At or beyond 25% of page width -> clamped to maxCornerRadiusDp (24dp)
        assertEquals(24f, computeMobileHeroSwipeCornerRadiusDp(-100f, 400f), 1e-4f)
        assertEquals(24f, computeMobileHeroSwipeCornerRadiusDp(250f, 400f), 1e-4f)
    }

    @Test
    fun ensureReadableMobilePillActiveTintLiftsDarkAccentsAndPreservesBrightAccents() {
        val brightYellow = Color(0xFFFFDC4E)
        assertEquals(brightYellow, ensureReadableMobilePillActiveTint(brightYellow))

        val darkMutedSlate = Color(0xFF2C3A4A)
        val liftedDark = ensureReadableMobilePillActiveTint(darkMutedSlate)
        assertTrue(liftedDark.red > darkMutedSlate.red)
        assertTrue(liftedDark.green > darkMutedSlate.green)
        assertTrue(liftedDark.blue > darkMutedSlate.blue)
        // Lifted color must be well above the minimum readable luminance
        val liftedLum = 0.2126f * liftedDark.red + 0.7152f * liftedDark.green + 0.0722f * liftedDark.blue
        assertTrue(liftedLum >= 0.42f, "Expected lifted luminance >= 0.42, got $liftedLum")

        val mutedPurple = Color(0xFF6B4E80)
        val liftedPurple = ensureReadableMobilePillActiveTint(mutedPurple)
        assertTrue(liftedPurple.red > mutedPurple.red)
        assertTrue(liftedPurple.blue > liftedPurple.green)
    }
}
