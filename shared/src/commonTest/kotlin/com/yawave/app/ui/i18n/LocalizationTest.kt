package com.yawave.app.ui.i18n

import com.yawave.app.audio.AudioEq
import com.yawave.app.network.YaMusicApi
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.HotkeyAction
import com.yawave.app.ui.state.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class LocalizationTest {

    @Test
    fun stringsForLangResolvesRussianAndEnglish() {
        assertSame(RuStrings, stringsForLang("ru"))
        assertSame(EnStrings, stringsForLang("en"))
        assertSame(EnStrings, stringsForLang("EN"))
        assertSame(RuStrings, stringsForLang("de"))
    }

    @Test
    fun allHotkeysThemesAndEqPresetsAreLocalized() {
        val cyrillic = Regex("[А-Яа-яЁё]")

        for (action in HotkeyAction.entries) {
            val ru = RuStrings.hotkeyLabel(action)
            val en = EnStrings.hotkeyLabel(action)
            assertTrue(ru.isNotBlank())
            assertTrue(en.isNotBlank())
            assertFalse(cyrillic.containsMatchIn(en), "English hotkey label contains Cyrillic: $en")
        }

        for (mode in ThemeMode.entries) {
            val ru = RuStrings.themeWithMode(mode)
            val en = EnStrings.themeWithMode(mode)
            assertTrue(ru.isNotBlank())
            assertTrue(en.isNotBlank())
            assertFalse(cyrillic.containsMatchIn(en), "English theme label contains Cyrillic: $en")
        }

        for (idx in AudioEq.PRESETS.indices) {
            val ru = RuStrings.eqPresetName(idx)
            val en = EnStrings.eqPresetName(idx)
            assertTrue(ru.isNotBlank())
            assertTrue(en.isNotBlank())
            assertFalse(cyrillic.containsMatchIn(en), "English EQ preset contains Cyrillic: $en")
        }

        assertEquals("Да", RuStrings.hostApprovalYes)
        assertEquals("Нет", RuStrings.hostApprovalNo)
        assertEquals("Yes", EnStrings.hostApprovalYes)
        assertEquals("No", EnStrings.hostApprovalNo)
        assertTrue(RuStrings.guestPlaybackControlledByHost.isNotBlank())
        assertTrue(EnStrings.guestPlaybackControlledByHost.isNotBlank())
        assertFalse(
            cyrillic.containsMatchIn(EnStrings.guestPlaybackControlledByHost),
            "English guestPlaybackControlledByHost contains Cyrillic: ${EnStrings.guestPlaybackControlledByHost}",
        )

        val protectionPairs = listOf(
            RuStrings.protectionRateLimitTitle to EnStrings.protectionRateLimitTitle,
            RuStrings.protectionRateLimitSubtitle(30) to EnStrings.protectionRateLimitSubtitle(30),
            RuStrings.protectionCaptchaTitle to EnStrings.protectionCaptchaTitle,
            RuStrings.protectionCaptchaSubtitle to EnStrings.protectionCaptchaSubtitle,
            RuStrings.protectionRestrictedTitle to EnStrings.protectionRestrictedTitle,
            RuStrings.protectionRestrictedSubtitle to EnStrings.protectionRestrictedSubtitle,
            RuStrings.protectionWaveShadowbanTitle to EnStrings.protectionWaveShadowbanTitle,
            RuStrings.protectionWaveShadowbanSubtitle to EnStrings.protectionWaveShadowbanSubtitle,
            RuStrings.protectionOpenYandex to EnStrings.protectionOpenYandex,
            RuStrings.protectionRetry to EnStrings.protectionRetry,
            RuStrings.protectionSwitchOfflineMode to EnStrings.protectionSwitchOfflineMode,
            RuStrings.protectionSwitchOfflineWave to EnStrings.protectionSwitchOfflineWave,
            RuStrings.adSubstitutedError to EnStrings.adSubstitutedError,
            RuStrings.settingsFreeAccountSafeModeTitle to EnStrings.settingsFreeAccountSafeModeTitle,
            RuStrings.settingsFreeAccountSafeModeDesc to EnStrings.settingsFreeAccountSafeModeDesc,
            RuStrings.settingsNetworkProxySharedIpWarning to EnStrings.settingsNetworkProxySharedIpWarning,
            RuStrings.qualityLosslessRequiresPlus to EnStrings.qualityLosslessRequiresPlus,
            RuStrings.qualityLosslessRequiresPlusHint to EnStrings.qualityLosslessRequiresPlusHint,
            RuStrings.autoDownloadsFreeAccountWarning to EnStrings.autoDownloadsFreeAccountWarning,
        )
        for ((ru, en) in protectionPairs) {
            assertTrue(ru.isNotBlank())
            assertTrue(en.isNotBlank())
            assertFalse(cyrillic.containsMatchIn(en), "English protection string contains Cyrillic: $en")
        }
    }

    @Test
    fun appStoreUsesLocalizedToastsWhenLanguageSwitches() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = YaMusicApi()
        val store = AppStore(api = api, scope = scope)

        try {
            assertEquals("ru", store.state.value.lang)
            store.clearCache()
            assertEquals(RuStrings.cacheCleared, store.state.value.toast)

            store.setLang("en")
            assertEquals("en", store.state.value.lang)
            assertEquals("en", api.lang)

            store.clearCache()
            assertEquals(EnStrings.cacheCleared, store.state.value.toast)

            store.setQuality(1)
            assertEquals(EnStrings.qualityToast(1), store.state.value.toast)
        } finally {
            store.release()
            api.close()
        }
    }

    @Test
    fun waveTextLocalizesToEnglishAndConfirmationReloadsApp() {
        assertEquals("My Vibe", localizeWaveText("Моя волна", "en"))
        assertEquals("Activity", localizeWaveText("Под занятие", "en"))
        assertEquals("Energetic", localizeWaveText("Бодрое", "en"))
        assertEquals("Моя волна", localizeWaveText("My Vibe", "ru"))

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = YaMusicApi()
        var reloadCount = 0
        val store = AppStore(api = api, scope = scope, onReloadApp = { reloadCount++ })

        try {
            store.requestLangChange("ru")
            assertEquals(null, store.state.value.activeModal)

            store.requestLangChange("en")
            assertEquals(
                com.yawave.app.ui.state.ActiveModal.ConfirmLanguageChange("en"),
                store.state.value.activeModal,
            )
            assertEquals(0, reloadCount)

            store.confirmLangChange("en")
            assertEquals("en", store.state.value.lang)
            assertEquals("en", api.lang)
            assertEquals(null, store.state.value.activeModal)
            assertEquals(1, reloadCount)
        } finally {
            store.release()
            api.close()
        }
    }
}
