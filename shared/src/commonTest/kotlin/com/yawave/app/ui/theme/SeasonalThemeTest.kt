package com.yawave.app.ui.theme

import com.yawave.app.network.YaMusicApi
import com.yawave.app.ui.state.AppIconVariant
import com.yawave.app.ui.state.AppSettingsStorage
import com.yawave.app.ui.state.AppStore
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
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class SeasonalThemeTest {

    @Test
    fun newYearSeasonDateBoundaries() {
        assertFalse(isNewYearSeason(12, 22))
        assertTrue(isNewYearSeason(12, 23))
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
}
