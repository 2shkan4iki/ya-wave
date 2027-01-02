package com.yawave.app.ui.theme

import androidx.compose.ui.graphics.Color
import com.yawave.app.network.YaMusicApi
import com.yawave.app.ui.components.MobileWaveBlobCache
import com.yawave.app.ui.shell.resolveMixPairColors
import com.yawave.app.ui.state.AppIconVariant
import com.yawave.app.ui.state.AppSettingsStorage
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.PersistedSettings
import com.yawave.app.network.model.RgbColor
import com.yawave.app.ui.wave.VibePalette
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class SeasonalThemeTest {

    @Test
    fun newYearSeasonDateBoundaries() {
        assertFalse(isNewYearSeason(12, 22))
        assertFalse(isNewYearSeason(12, 23))
        assertFalse(isNewYearSeason(12, 24))
        assertTrue(isNewYearSeason(12, 25))
        assertTrue(isNewYearSeason(12, 28))
        assertTrue(isNewYearSeason(12, 31))
        assertTrue(isNewYearSeason(1, 1))
        assertTrue(isNewYearSeason(1, 7))
        assertTrue(isNewYearSeason(1, 15))
        assertFalse(isNewYearSeason(1, 16))
        assertFalse(isNewYearSeason(6, 15))
        assertFalse(isNewYearSeason(11, 30))
        // Invalid calendar edge values
        assertFalse(isNewYearSeason(12, 32))
        assertFalse(isNewYearSeason(1, 0))
    }

    @Test
    fun effectiveAppIconRespectsUserChoiceAndSeason() {
        // In season, user never picked an icon -> auto-apply Winter
        assertEquals(
            AppIconVariant.Winter,
            resolveEffectiveAppIcon(
                appIcon = AppIconVariant.Default,
                appIconUserSelected = false,
                isNewYearThemeActive = true,
            ),
        )
        // In season, user explicitly chose Default -> keep Default
        assertEquals(
            AppIconVariant.Default,
            resolveEffectiveAppIcon(
                appIcon = AppIconVariant.Default,
                appIconUserSelected = true,
                isNewYearThemeActive = true,
            ),
        )
        // In season, existing user chose Teal (even if flag false) -> keep Teal
        assertEquals(
            AppIconVariant.Teal,
            resolveEffectiveAppIcon(
                appIcon = AppIconVariant.Teal,
                appIconUserSelected = false,
                isNewYearThemeActive = true,
            ),
        )
        // Out of season (or toggle disabled), Winter falls back to Default
        assertEquals(
            AppIconVariant.Default,
            resolveEffectiveAppIcon(
                appIcon = AppIconVariant.Winter,
                appIconUserSelected = true,
                isNewYearThemeActive = false,
            ),
        )
        // Toggle disabled while untouched Default -> Default
        assertEquals(
            AppIconVariant.Default,
            resolveEffectiveAppIcon(
                appIcon = AppIconVariant.Default,
                appIconUserSelected = false,
                isNewYearThemeActive = false,
            ),
        )
        // Out of season, user-chosen Blue stays Blue
        assertEquals(
            AppIconVariant.Blue,
            resolveEffectiveAppIcon(
                appIcon = AppIconVariant.Blue,
                appIconUserSelected = true,
                isNewYearThemeActive = false,
            ),
        )
    }

    @Test
    fun storeTogglesNewYearThemeAndPreservesPersistedIconChoice() = runTest {
        var persisted = PersistedSettings()
        val storage = object : AppSettingsStorage {
            override fun load(): PersistedSettings = persisted
            override fun save(settings: PersistedSettings) {
                persisted = settings
            }
        }
        val engine = MockEngine {
            respond(
                content = """{"result":{}}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val api = YaMusicApi(HttpClient(engine))

        // Fresh user during season: winter theme active, winter icon auto-selected without overwriting persisted Default
        val store = AppStore(
            api = api,
            scope = backgroundScope,
            settingsStorage = storage,
            initialIsNewYearSeason = true,
        )
        assertTrue(store.state.value.isNewYearThemeActive)
        assertEquals(AppIconVariant.Default, store.state.value.appIcon)
        assertFalse(store.state.value.appIconUserSelected)
        assertEquals(AppIconVariant.Winter, store.state.value.effectiveAppIcon)

        // Toggling off deactivates winter theme and reverts effective icon to Default
        store.setNewYearThemeEnabled(false)
        assertFalse(store.state.value.isNewYearThemeActive)
        assertFalse(persisted.newYearThemeEnabled)
        assertEquals(AppIconVariant.Default, store.state.value.effectiveAppIcon)

        // Toggling back on restores winter icon
        store.setNewYearThemeEnabled(true)
        assertTrue(store.state.value.isNewYearThemeActive)
        assertEquals(AppIconVariant.Winter, store.state.value.effectiveAppIcon)

        // Explicitly choosing Default marks appIconUserSelected = true so winter no longer overrides it
        store.setAppIcon(AppIconVariant.Default)
        assertTrue(store.state.value.appIconUserSelected)
        assertTrue(persisted.appIconUserSelected)
        assertEquals(AppIconVariant.Default, store.state.value.effectiveAppIcon)

        // Existing persisted non-default icon from older version is treated as user-selected
        val legacyDecoded = PersistedSettings.decodeOrDefault("""{"appIcon":"pink"}""")
        assertEquals(AppIconVariant.Pink.id, legacyDecoded.appIcon)
        assertTrue(legacyDecoded.appIconUserSelected)

        api.close()
    }

    @Test
    fun winterWavePaletteBlendsTrackColorWhilePreservingWinterFeel() {
        assertEquals(VibePalette.WINTER, VibePalette.winterFromRgb(null))

        val warmRedTrack = RgbColor(235, 50, 45)
        val blended = VibePalette.winterFromRgb(warmRedTrack)
        // Top stays snowy-bright, middle/bottom shift away from pure cyan/blue toward track color
        assertTrue(blended.top.l >= 0.85, "Winter top should remain snow-bright: ${blended.top}")
        assertTrue(blended.middle.h != VibePalette.WINTER.middle.h, "Middle hue should blend with track")
        assertTrue(blended.bottom.h != VibePalette.WINTER.bottom.h, "Bottom hue should blend with track")
        assertTrue(blended.middle.l in 0.54..0.68, "Middle should keep frosty lightness: ${blended.middle}")
    }

    @Test
    fun winterThemeColorsDifferAndPreserveContrast() {
        val winterDark = createYaWaveColors(dark = true, isNewYearTheme = true)
        assertEquals(Color(0xFF050B14), winterDark.backgroundColorPrimaryEnabledBasic)
        assertEquals(Color(0xFF0B1624), winterDark.backgroundColorPrimaryEnabledContent)
        assertEquals(Color(0xFF5CC3FF), winterDark.controlsColorPrimaryDefaultEnabled)
        assertEquals(Color(0xFF041423), winterDark.controlsColorPrimaryOnDefaultEnabled)

        val winterLight = createYaWaveColors(dark = false, isNewYearTheme = true)
        assertEquals(Color(0xFFEAF4FC), winterLight.backgroundColorPrimaryEnabledBasic)
        assertEquals(Color(0xFFF7FBFF), winterLight.backgroundColorPrimaryEnabledContent)
        assertEquals(Color(0xFF1D74CE), winterLight.controlsColorPrimaryDefaultEnabled)
        assertEquals(Color(0xFFFFFFFF), winterLight.controlsColorPrimaryOnDefaultEnabled)

        val standardDark = createYaWaveColors(dark = true, isNewYearTheme = false)
        assertNotEquals(Color(0xFF050B14), standardDark.backgroundColorPrimaryEnabledBasic)
        assertNotEquals(Color(0xFF5CC3FF), standardDark.controlsColorPrimaryDefaultEnabled)
    }

    @Test
    fun winterAccentPrecedenceRespectsCustomAndTrackAccent() {
        val (customDefault, accentDefault) = ColorExtractor.resolveEffectiveAccent(
            trackColorAccent = false,
            accentColorHex = ColorExtractor.DEFAULT_ACCENT_HEX,
            trackColor = null,
        )
        assertFalse(customDefault)
        assertEquals(
            Color(0xFF5CC3FF),
            createYaWaveColors(
                dark = true,
                customAccent = customDefault,
                accent = accentDefault,
                isNewYearTheme = true,
            ).controlsColorPrimaryDefaultEnabled,
        )
        assertEquals(
            Color(0xFF1D74CE),
            createYaWaveColors(
                dark = false,
                customAccent = customDefault,
                accent = accentDefault,
                isNewYearTheme = true,
            ).controlsColorPrimaryDefaultEnabled,
        )

        val (customTrackNull, accentTrackNull) = ColorExtractor.resolveEffectiveAccent(
            trackColorAccent = true,
            accentColorHex = ColorExtractor.DEFAULT_ACCENT_HEX,
            trackColor = null,
        )
        assertFalse(customTrackNull)
        assertEquals(
            Color(0xFF5CC3FF),
            createYaWaveColors(
                dark = true,
                customAccent = customTrackNull,
                accent = accentTrackNull,
                isNewYearTheme = true,
            ).controlsColorPrimaryDefaultEnabled,
        )

        val (customTrack, accentTrack) = ColorExtractor.resolveEffectiveAccent(
            trackColorAccent = true,
            accentColorHex = ColorExtractor.DEFAULT_ACCENT_HEX,
            trackColor = RgbColor(220, 80, 60),
        )
        assertTrue(customTrack)
        val trackColors = createYaWaveColors(
            dark = true,
            customAccent = customTrack,
            accent = accentTrack,
            isNewYearTheme = true,
        )
        assertNotEquals(Color(0xFF5CC3FF), trackColors.controlsColorPrimaryDefaultEnabled)
        assertEquals(accentTrack.primary, trackColors.controlsColorPrimaryDefaultEnabled)

        val (customHex, accentHex) = ColorExtractor.resolveEffectiveAccent(
            trackColorAccent = false,
            accentColorHex = "#F73164",
            trackColor = null,
        )
        assertTrue(customHex)
        val hexColors = createYaWaveColors(
            dark = true,
            customAccent = customHex,
            accent = accentHex,
            isNewYearTheme = true,
        )
        assertNotEquals(Color(0xFF5CC3FF), hexColors.controlsColorPrimaryDefaultEnabled)
        assertEquals(accentHex.primary, hexColors.controlsColorPrimaryDefaultEnabled)
    }

    @Test
    fun winterSnowParticlesAreDeterministicAndBounded() {
        val flakes = buildSnowflakes(44)
        assertEquals(44, flakes.size)
        assertEquals(flakes, buildSnowflakes(44))
        for (flake in flakes) {
            assertTrue(flake.xFrac in 0f..1f, "xFrac out of bounds: ${flake.xFrac}")
            assertTrue(flake.yOffset in 0f..1f, "yOffset out of bounds: ${flake.yOffset}")
            assertTrue(flake.radiusDp > 0f, "radiusDp must be positive: ${flake.radiusDp}")
            assertTrue(flake.speedPerSec > 0f, "speedPerSec must be positive: ${flake.speedPerSec}")
            assertTrue(flake.alpha > 0f, "alpha must be positive: ${flake.alpha}")
        }
        assertTrue(buildSnowflakes(0).isEmpty())
    }

    @Test
    fun winterVisualHelpersProvideIcyFallbacks() {
        assertEquals(WinterPalette.FallbackThemeRgb, MobileWaveBlobCache.tintFor(null, isWinter = true))

        val (darkOut, darkIn) = resolveMixPairColors(
            outgoing = null,
            incoming = null,
            isDark = true,
            defaultAccent = Color.Transparent,
            isWinter = true,
        )
        assertNotEquals(darkOut, darkIn)
        assertTrue(darkOut.blue > darkOut.red, "Winter dark outgoing should be cool: $darkOut")
        assertTrue(darkIn.blue > darkIn.red, "Winter dark incoming should be cool: $darkIn")

        val (lightOut, lightIn) = resolveMixPairColors(
            outgoing = null,
            incoming = null,
            isDark = false,
            defaultAccent = Color.Transparent,
            isWinter = true,
        )
        assertNotEquals(lightOut, lightIn)
        assertTrue(lightOut.blue > lightOut.red, "Winter light outgoing should be cool: $lightOut")
        assertTrue(lightIn.blue > lightIn.red, "Winter light incoming should be cool: $lightIn")
    }

    @Test
    fun newYearThemeEnabledByDefaultAndRefreshesOnSeasonChange() = runTest {
        assertTrue(PersistedSettings().newYearThemeEnabled)
        assertTrue(PersistedSettings.decodeOrDefault("{}").newYearThemeEnabled)
        assertTrue(AppUiState().newYearThemeEnabled)

        var persisted = PersistedSettings()
        val storage = object : AppSettingsStorage {
            override fun load(): PersistedSettings = persisted
            override fun save(settings: PersistedSettings) {
                persisted = settings
            }
        }
        val engine = MockEngine {
            respond(
                content = """{"result":{}}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val api = YaMusicApi(HttpClient(engine))

        val store = AppStore(
            api = api,
            scope = backgroundScope,
            settingsStorage = storage,
            initialIsNewYearSeason = false,
        )
        assertFalse(store.state.value.isNewYearSeason)
        assertFalse(store.state.value.isNewYearThemeActive)
        assertEquals(AppIconVariant.Default, store.state.value.effectiveAppIcon)

        store.refreshSeasonalTheme(true)
        assertTrue(store.state.value.isNewYearSeason)
        assertTrue(store.state.value.isNewYearThemeActive)
        assertEquals(AppIconVariant.Winter, store.state.value.effectiveAppIcon)

        store.refreshSeasonalTheme(false)
        assertFalse(store.state.value.isNewYearSeason)
        assertFalse(store.state.value.isNewYearThemeActive)
        assertEquals(AppIconVariant.Default, store.state.value.effectiveAppIcon)

        api.close()
    }

    @Test
    fun disablingNewYearThemeResetsExplicitWinterIconAndDevForce() = runTest {
        var persisted = PersistedSettings()
        val storage = object : AppSettingsStorage {
            override fun load(): PersistedSettings = persisted
            override fun save(settings: PersistedSettings) {
                persisted = settings
            }
        }
        val engine = MockEngine {
            respond(
                content = """{"result":{}}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val api = YaMusicApi(HttpClient(engine))

        val store = AppStore(
            api = api,
            scope = backgroundScope,
            settingsStorage = storage,
            initialIsNewYearSeason = true,
        )

        // Explicitly select Winter icon and enable devForceNewYearTheme
        store.setDevForceNewYearTheme(true)
        store.setAppIcon(AppIconVariant.Winter)
        assertEquals(AppIconVariant.Winter, store.state.value.appIcon)
        assertTrue(store.state.value.appIconUserSelected)
        assertEquals(AppIconVariant.Winter, store.state.value.effectiveAppIcon)

        // Disabling New Year theme clears devForceNewYearTheme=true and resets Winter -> Default
        store.setNewYearThemeEnabled(false)
        assertFalse(store.state.value.isNewYearThemeActive)
        assertEquals(null, store.state.value.devForceNewYearTheme)
        assertEquals(AppIconVariant.Default, store.state.value.appIcon)
        assertFalse(store.state.value.appIconUserSelected)
        assertEquals(AppIconVariant.Default, store.state.value.effectiveAppIcon)
        assertEquals(AppIconVariant.Default.id, persisted.appIcon)
        assertFalse(persisted.appIconUserSelected)

        // Forcing New Year theme off via dev toggle also resets Winter -> Default
        store.setNewYearThemeEnabled(true)
        store.setAppIcon(AppIconVariant.Winter)
        assertEquals(AppIconVariant.Winter, store.state.value.appIcon)
        store.setDevForceNewYearTheme(false)
        assertFalse(store.state.value.isNewYearThemeActive)
        assertEquals(AppIconVariant.Default, store.state.value.appIcon)
        assertFalse(store.state.value.appIconUserSelected)
        assertEquals(AppIconVariant.Default, store.state.value.effectiveAppIcon)

        api.close()
    }

    @Test
    fun afterJan15WinterIconResetsToDefaultEvenWhenUserSelected() = runTest {
        assertFalse(isNewYearSeason(1, 16))
        assertEquals(
            AppIconVariant.Default,
            resolveEffectiveAppIcon(
                appIcon = AppIconVariant.Winter,
                appIconUserSelected = true,
                isNewYearThemeActive = isNewYearSeason(1, 16),
            ),
        )

        var persisted = PersistedSettings(
            appIcon = AppIconVariant.Winter.id,
            appIconUserSelected = true,
            newYearThemeEnabled = true,
        )
        val storage = object : AppSettingsStorage {
            override fun load(): PersistedSettings = persisted
            override fun save(settings: PersistedSettings) {
                persisted = settings
            }
        }
        val engine = MockEngine {
            respond(
                content = """{"result":{}}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val api = YaMusicApi(HttpClient(engine))

        val store = AppStore(
            api = api,
            scope = backgroundScope,
            settingsStorage = storage,
            initialIsNewYearSeason = true,
        )
        assertEquals(AppIconVariant.Winter, store.state.value.effectiveAppIcon)

        // Season ends (Jan 16): refreshSeasonalTheme(false) resets persisted Winter icon to Default
        store.refreshSeasonalTheme(false)
        assertFalse(store.state.value.isNewYearSeason)
        assertFalse(store.state.value.isNewYearThemeActive)
        assertEquals(AppIconVariant.Default, store.state.value.appIcon)
        assertFalse(store.state.value.appIconUserSelected)
        assertEquals(AppIconVariant.Default, store.state.value.effectiveAppIcon)
        assertEquals(AppIconVariant.Default.id, persisted.appIcon)
        assertFalse(persisted.appIconUserSelected)

        api.close()
    }
}
