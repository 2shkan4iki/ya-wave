package com.yawave.app.ui.i18n

import androidx.compose.runtime.staticCompositionLocalOf
import com.yawave.app.audio.DjAutoIntensity
import com.yawave.app.audio.DjAutoScope
import com.yawave.app.audio.DjColorFilterType
import com.yawave.app.audio.DjCuePointKind
import com.yawave.app.audio.DjInPhraseTarget
import com.yawave.app.audio.DjLimiterMode
import com.yawave.app.audio.DjMixInMode
import com.yawave.app.audio.DjMixOutMode
import com.yawave.app.audio.DjPhraseZone
import com.yawave.app.audio.DjPreset
import com.yawave.app.audio.DjTempoSyncMode
import com.yawave.app.audio.DjTransitionStyle
import com.yawave.app.audio.DjVolumeCurve
import com.yawave.app.ui.state.AppIconVariant
import com.yawave.app.ui.state.HotkeyAction
import com.yawave.app.ui.state.ThemeMode

/**
 * Strongly-typed UI string table for YaWave.
 * Provided to the Compose tree via [LocalStrings] based on [com.yawave.app.ui.state.AppUiState.lang].
 */
interface AppStrings {
    val langCode: String

    // Navigation & sections
    val navWave: String
    val navWaveShort: String
    val navSearch: String
    val navTrends: String
    val navTrendsShort: String
    val navConcerts: String
    val navNonMusic: String
    val navNonMusicShort: String
    val navCollection: String
    val navProfile: String
    val navSectionFallback: String
    val navWaveForTwoSuffix: String
    val back: String
    val close: String
    val cancel: String
    val confirm: String
    val apply: String
    val save: String
    val create: String
    val delete: String
    val deletePlaylist: String
    val orWord: String
    val reset: String
    val clear: String
    val more: String
    val open: String
    val openInBrowser: String
    val retry: String
    val collapse: String
    val readMore: String
    val emptyHere: String
    val loadingError: String
    val authRequired: String

    // Common media & actions
    val play: String
    val listen: String
    val pause: String
    val previous: String
    val next: String
    val shuffle: String
    val repeat: String
    val volume: String
    val like: String
    val unlike: String
    val dislike: String
    val removeFromCollection: String
    val addToCollection: String
    val removeFromLikes: String
    val removeFromLiked: String
    val removeFromDisliked: String
    val repeatTrack: String
    val pin: String
    val unpin: String
    val pinWave: String
    val unpinWave: String
    val share: String
    val copyLink: String
    val linkCopied: String
    val htmlCode: String
    val htmlCodeCopied: String
    val download: String
    val downloadUnavailable: String
    val trailer: String
    val trailerAlbum: String
    val trailerArtist: String
    val trailerPlaylist: String
    val listenFull: String
    val trailerUnavailable: String
    val track: String
    val album: String
    val albumWord: String
    val singleWord: String
    val artist: String
    val playlist: String
    val playlistWord: String
    val likesTitle: String
    val dislikesTitle: String
    val explicitAgeRestriction: String
    val ageRestriction18: String

    // Player & Fullscreen & TrackInfoPanel
    val nothingPlaying: String
    val nowPlaying: String
    fun nowPlayingSource(source: String): String
    fun sourceLabel(source: String): String
    val queue: String
    val nextInQueue: String
    val openQueue: String
    val lyrics: String
    val lyricsTab: String
    val showLyrics: String
    val noLyricsYet: String
    fun lyricsWriters(writers: String): String
    val similarTracks: String
    val similarArtists: String
    val trackMenu: String
    val aboutTrack: String
    val soundSettings: String
    val playNext: String
    val addToQueue: String
    val addToQueueEnd: String
    val addToPlaylist: String
    val goToAlbum: String
    val goToArtist: String
    val goToArtists: String
    val trackAddedNext: String
    val trackAddedToEnd: String
    val tracksAddedNext: String
    val tracksAddedToEnd: String
    val audioLoadFailed: String

    // Sleep timer & mobile fullscreen player
    val sleepTimer: String
    val sleepTimerEndOfTrack: String
    val sleepTimerStart: String
    val sleepTimerStop: String
    val sleepTimerActiveEndOfTrack: String
    fun sleepTimerSetMinutes(minutes: Int): String
    val sleepTimerCancelled: String
    fun monthlyListeners(count: String): String
    val listenersPerMonthShort: String
    val listenersPerMonthLabel: String

    // Wave
    val myWave: String
    val myWaveForTwo: String
    val myWaveByTrack: String
    val myWaveByAlbum: String
    val myWaveByPlaylist: String
    val myWaveByArtist: String
    val myWaveByCollection: String
    val familiarToYou: String
    val familiarInCollection: String
    val familiarInMyWave: String
    val filterAll: String
    val tuneWave: String
    val tuneWaveShort: String
    val backToMyWave: String
    val waveSettingsTitle: String
    val waveSettingsLoadFailed: String
    val waveStartFailed: String
    val offlineWave: String
    val offlineWaveEmpty: String
    val offlineWavePersonalOnly: String
    val offlineWaveTuningUnavailable: String
    val waveNextLoadFailed: String
    val waveForTwoCreateFailed: String
    fun waveForTwoInvite(id: String): String

    // Auth
    val authSubtitle: String
    val authButton: String
    fun authEnterCodeAt(url: String): String
    fun authOpenUrl(url: String): String
    val authScanQrHint: String
    val authWaitingBrowser: String
    val authClickToCopy: String
    val authCodeCopied: String
    fun authCodeValidFor(mmss: String): String
    fun authPlatform(platformName: String): String
    val logout: String
    val userFallback: String

    // Account menu & Modals
    val appearance: String
    val themeSystem: String
    val themeLight: String
    val themeDark: String
    fun themeWithMode(mode: ThemeMode): String
    val language: String
    val languageRussian: String
    val languageEnglish: String
    val languageChangeTitle: String
    fun languageChangeMessage(languageName: String): String
    val settings: String
    val hotkeys: String
    val listeningHistory: String
    val aboutApp: String
    val unofficialClient: String
    val aboutDisclaimer: String
    val aboutUserAgreement: String
    val aboutRecommendationRules: String
    val aboutCopyrightHolders: String
    val aboutHelp: String
    val updatesTitle: String
    val updateCheckAction: String
    val updateChecking: String
    val updateUpToDate: String
    fun updateAvailable(version: String): String
    val updateTapToInstall: String
    val updateInstallAction: String
    val updateOpenRelease: String
    fun updateDownloading(percent: Int?): String
    fun updateDownloadedTo(path: String): String
    val updatePermissionRequired: String
    fun updateError(message: String): String
    val newPlaylist: String
    val createPlaylist: String
    val editPlaylist: String
    val playlistTitleLabel: String
    val playlistTitlePlaceholder: String
    val playlistDescriptionLabel: String
    val editTitle: String
    val editDescription: String
    val addDescription: String
    val changeCover: String
    val changeCoverUnavailable: String
    val openPlaylist: String

    // Sound quality & Equalizer
    val audioQuality: String
    val qualitySuperb: String
    val qualitySuperbDesc: String
    val qualitySuperbMenuDesc: String
    val qualityOptimal: String
    val qualityOptimalDesc: String
    val qualityEconomy: String
    val qualityEconomyDesc: String
    fun qualityToast(quality: Int): String
    val equalizer: String
    val eqPreamp: String
    val enabledLabel: String
    val disabledLabel: String
    fun eqPresetName(index: Int): String

    // Settings page
    val settingsGroupPlayback: String
    val settingsGroupInterface: String
    val settingsGroupDataSystem: String
    val settingsGroupAccount: String
    val settingsPlaybackMixingGroup: String
    val settingsPlaybackPlaylistsLyricsGroup: String
    val settingsPlaybackContentGroup: String
    val settingsSystemLanguageGroup: String
    val settingsSystemPerformanceGroup: String
    val settingsSystemAppGroup: String
    val settingsSystemDiagnosticsGroup: String
    val settingsSloplessDetectionGroup: String
    val settingsSloplessFilteringGroup: String
    val settingsCensorshipReplacementsGroup: String
    val settingsStorageAutoDownloadsGroup: String
    val settingsStorageLimitsGroup: String
    val settingsNetworkConnectionGroup: String
    val settingsNetworkBypassGroup: String
    val settingsGeneralPlayback: String
    val settingsAppearance: String
    val settingsSlopless: String
    val settingsCensorship: String
    val settingsSystem: String
    val settingsDjMix: String
    val settingsDjMixDesc: String
    val settingsDjStatusOff: String
    val settingsDjStatusV1: String
    fun settingsDjStatusV2Auto(scope: String): String
    fun settingsDjStatusV2(preset: String, durationText: String): String
    val settingsDjOpenStudio: String
    val settingsDjOpenStudioDesc: String
    val settingsDjCrossfadeConflict: String
    val settingsDjSwitchToDjMix: String
    val settingsDjTelemetryMixing: String
    val settingsDjBpmUnknown: String
    fun settingsDjBpmValue(bpm: Int): String
    val settingsDjEngineTitle: String
    val settingsDjEngineV1Title: String
    val settingsDjEngineV1Subtitle: String
    val settingsDjEngineV2Title: String
    val settingsDjEngineV2Subtitle: String
    val settingsDjV2ModeTitle: String
    val settingsDjV2ModeAutoTitle: String
    val settingsDjV2ModeAutoSubtitle: String
    val settingsDjV2ModeManualTitle: String
    val settingsDjV2ModeManualSubtitle: String
    val settingsDjMixMapTitle: String
    val settingsDjMixMapStatusFull: String
    val settingsDjMixMapStatusAnalyzing: String
    val settingsDjMixMapStatusDemo: String
    val settingsDjMixMapStatusMetadata: String
    val settingsDjMixMapTrackADemo: String
    val settingsDjMixMapTrackBDemo: String
    fun settingsDjMixMapOutBadge(timeText: String, kindLabel: String): String
    fun settingsDjMixMapInBadge(timeText: String, kindLabel: String): String
    val settingsDjUnitBeats: String
    fun settingsDjMixMapVocalClash(pct: Int): String
    fun djCuePointKindLabel(kind: DjCuePointKind): String
    val settingsDjAutoStrategyTitle: String
    val settingsDjAutoScope: String
    val settingsDjAutoScopeDesc: String
    fun djAutoScopeLabel(scope: DjAutoScope): String
    val settingsDjAutoIntensity: String
    val settingsDjAutoIntensityDesc: String
    fun djAutoIntensityLabel(intensity: DjAutoIntensity): String
    val settingsDjAutoAllowMidOut: String
    val settingsDjAutoAllowMidOutDesc: String
    val settingsDjAutoAllowMidIn: String
    val settingsDjAutoAllowMidInDesc: String
    val settingsDjAutoOutWindow: String
    val settingsDjAutoInWindow: String
    val settingsDjAutoFxTitle: String
    val settingsDjAutoAllowTempoSync: String
    val settingsDjAutoAllowTempoSyncDesc: String
    val settingsDjAutoAllowColorFx: String
    val settingsDjAutoAllowColorFxDesc: String
    val settingsDjAutoAllowVinylBrake: String
    val settingsDjAutoAllowVinylBrakeDesc: String
    val settingsDjMixOutMode: String
    fun djMixOutModeLabel(mode: DjMixOutMode): String
    val settingsDjMixOutPercent: String
    val settingsDjMixOutTimestamp: String
    val settingsDjMixOutPhraseZone: String
    val settingsDjMixOutPhraseZoneDesc: String
    fun djPhraseZoneLabel(zone: DjPhraseZone): String
    val settingsDjMixInMode: String
    fun djMixInModeLabel(mode: DjMixInMode): String
    val settingsDjMixInPercent: String
    val settingsDjMixInTimestamp: String
    val settingsDjMixInPhraseTarget: String
    val settingsDjMixInPhraseTargetDesc: String
    fun djInPhraseTargetLabel(target: DjInPhraseTarget): String
    val settingsDjV1CardTitle: String
    val settingsDjV1SpecDurationLabel: String
    val settingsDjV1SpecDurationValue: String
    val settingsDjV1SpecCrossLabel: String
    val settingsDjV1SpecCrossValue: String
    val settingsDjV1SpecSwapLabel: String
    val settingsDjV1SpecSwapValue: String
    val settingsDjUpgradeToV2: String
    val settingsDjVisualizerTitle: String
    val settingsDjPreviewPlay: String
    val settingsDjPreviewStop: String
    val settingsDjLegendOutVol: String
    val settingsDjLegendOutBass: String
    val settingsDjLegendInVol: String
    val settingsDjLegendInBass: String
    val settingsDjLegendFilter: String
    val settingsDjLegendEcho: String
    val settingsDjLegendSwapZone: String
    val settingsDjReadoutOut: String
    val settingsDjReadoutIn: String
    val settingsDjReadoutFilter: String
    val settingsDjReadoutSpeed: String
    val settingsDjPresetsTitle: String
    fun djPresetLabel(preset: DjPreset): String
    val settingsDjSectionTiming: String
    val settingsDjDuration: String
    val settingsDjEarlyOutro: String
    val settingsDjEarlyOutroDesc: String
    val settingsDjCueInSkip: String
    val settingsDjCueInSkipDesc: String
    val settingsDjMinTrackLength: String
    val settingsDjMinTrackLengthDesc: String
    val settingsDjSmartOutroTrim: String
    val settingsDjSmartOutroTrimDesc: String
    val settingsDjMixOnManualSkip: String
    val settingsDjMixOnManualSkipDesc: String
    val settingsDjManualSkipDuration: String
    val settingsDjSectionCurves: String
    val settingsDjTransitionStyle: String
    fun djTransitionStyleLabel(style: DjTransitionStyle): String
    val settingsDjVolumeCurve: String
    fun djVolumeCurveLabel(curve: DjVolumeCurve): String
    val settingsDjCurveTension: String
    val settingsDjCurveTensionDesc: String
    val settingsDjOverlapRatio: String
    val settingsDjOverlapRatioDesc: String
    val settingsDjSectionIsolator: String
    val settingsDjLowCrossHz: String
    val settingsDjLowCrossHzDesc: String
    val settingsDjHighCrossHz: String
    val settingsDjHighCrossHzDesc: String
    val settingsDjBassSwapPoint: String
    val settingsDjBassSwapPointDesc: String
    val settingsDjBassSwapWidth: String
    val settingsDjBassSwapWidthDesc: String
    val settingsDjBassKillDb: String
    val settingsDjBassKillDbDesc: String
    val settingsDjBassFullKill: String
    val settingsDjMidDuckDepth: String
    val settingsDjMidDuckDepthDesc: String
    val settingsDjHighBlend: String
    val settingsDjHighBlendDesc: String
    val settingsDjFilterOrder24Db: String
    val settingsDjFilterOrder24DbDesc: String
    val settingsDjFilterOrder24DbShort: String
    val settingsDjFilterOrder12DbShort: String
    val settingsDjSectionColorFx: String
    val settingsDjFilterType: String
    fun djColorFilterTypeLabel(type: DjColorFilterType): String
    val settingsDjFilterResonanceQ: String
    val settingsDjFilterResonanceQDesc: String
    val settingsDjFilterSweepDepth: String
    val settingsDjFilterSweepDepthDesc: String
    val settingsDjEchoTailEnabled: String
    val settingsDjEchoTailEnabledDesc: String
    val settingsDjEchoDelayMs: String
    val settingsDjEchoDelayMsDesc: String
    val settingsDjEchoFeedback: String
    val settingsDjEchoFeedbackDesc: String
    val settingsDjEchoWetMix: String
    val settingsDjEchoWetMixDesc: String
    val settingsDjVinylBrakeDepth: String
    val settingsDjVinylBrakeDepthDesc: String
    val settingsDjSectionTempoMastering: String
    val settingsDjBeatQuantizeSwap: String
    val settingsDjBeatQuantizeSwapDesc: String
    val settingsDjTempoSyncMode: String
    fun djTempoSyncModeLabel(mode: DjTempoSyncMode): String
    val settingsDjMaxPitchShiftPct: String
    val settingsDjMaxPitchShiftPctDesc: String
    val settingsDjKeyLock: String
    val settingsDjKeyLockDesc: String
    val settingsDjAutoGainMatch: String
    val settingsDjAutoGainMatchDesc: String
    val settingsDjLimiterMode: String
    fun djLimiterModeLabel(mode: DjLimiterMode): String
    val settingsDjLimiterCeilingDb: String
    val settingsDjLimiterCeilingDbDesc: String
    val settingsUnitSec: String
    val settingsUnitHz: String
    val settingsUnitKHz: String
    val settingsUnitMs: String
    val settingsUnitDb: String
    val settingsColorsGroup: String
    val settingsNewYearTheme: String
    val settingsNewYearThemeDesc: String
    val settingsTrackColor: String
    val settingsTrackColorDesc: String
    val settingsAccentColor: String
    val settingsAppIcon: String
    fun appIconName(variant: AppIconVariant): String
    val settingsApply: String
    val settingsFullscreenPlayerGroup: String
    val settingsPlayerBlurredBg: String
    val settingsPlayerBlurredBgDesc: String
    val settingsPlayerBeatPulse: String
    val settingsPlayerBeatPulseDesc: String
    val settingsPlayerCoverShake: String
    val settingsPlayerCoverShakeDesc: String
    val settingsPlayerPulseSharpness: String
    val settingsMixTransitionAnimation: String
    val settingsMixTransitionAnimationDesc: String
    val settingsCoverTransitionStyle: String
    val settingsCoverTransitionStyleDesc: String
    val coverTransitionDepthDissolve: String
    val coverTransitionCinemaWipe: String
    val coverTransitionCoverFlow: String
    val coverTransitionSpin: String
    val settingsPlayerVideoClips: String
    val settingsPlayerVideoClipsDesc: String
    val settingsMyWaveScreenGroup: String
    val settingsWaveLiveAura: String
    val settingsWaveLiveAuraDesc: String
    val settingsWaveAuraPulse: String
    val settingsWaveAuraPulseDesc: String
    val settingsWaveVideoClips: String
    val settingsWaveVideoClipsDesc: String
    val settingsWaveTrackCover: String
    val settingsWaveFps: String
    val settingsWaveFpsVsync: String
    val settingsSloplessDetectAi: String
    val settingsSloplessDetectAiDesc: String
    val settingsSloplessBlockAi: String
    val settingsSloplessBlockAiDesc: String
    val settingsSloplessHideFromLists: String
    val settingsSloplessHideFromListsDesc: String
    val settingsSloplessMode: String
    val settingsSloplessModeBalanced: String
    val settingsSloplessModeBalancedDesc: String
    val settingsSloplessModeParanoid: String
    val settingsSloplessModeParanoidDesc: String
    val settingsSloplessModeTrackOnly: String
    val settingsSloplessModeTrackOnlyDesc: String
    val settingsSloplessArtistThreshold: String
    val sloplessSkippedToast: String
    val settingsUncensoredTracks: String
    val settingsUncensoredTracksDesc: String
    val replaceTrackAudio: String
    val removeLocalReplacement: String
    val replaceAudioDialogTitle: String
    val localReplacementApplied: String
    val localReplacementRemoved: String
    val settingsExportLocalReplacements: String
    val settingsExportLocalReplacementsDesc: String
    val settingsImportLocalReplacements: String
    val settingsImportLocalReplacementsDesc: String
    val settingsCensorshipAddTrackToDb: String
    val settingsCensorshipAddTrackToDbDesc: String
    val exportLocalNone: String
    fun exportLocalSuccess(count: Int): String
    fun importLocalSuccess(count: Int, hasMetadata: Boolean): String
    val settingsNetwork: String
    val settingsNetworkBypass451: String
    val settingsNetworkBypass451Desc: String
    val settingsNetworkProxySource: String
    val settingsNetworkProxyBuiltIn: String
    val settingsNetworkProxyCustom: String
    val settingsNetworkProxyCustomDesc: String
    val settingsNetworkProxyPlaceholder: String
    val settingsNetworkProxySaved: String
    val settingsNetworkProxyInvalid: String
    val bypass451PromptTitle: String
    val bypass451PromptDescription: String
    val bypass451PromptEnable: String
    val bypass451PromptSkip: String
    val bypass451PromptUseCustom: String
    val settingsNetworkErrorLogs: String
    val settingsNetworkErrorLogsDesc: String
    val errorLogEmpty: String
    val settingsWaveMotion: String
    val settingsWaveMotionDesc: String
    val settingsSidebarSections: String
    val settingsNavigationBar: String
    val settingsNormalizeVolume: String
    val settingsCrossfade: String
    val settingsCrossfadeDesc: String
    fun secondsShort(seconds: Int): String
    val settingsAddToEnd: String
    val settingsAllowExplicit: String
    val settingsAllowExplicitDesc: String
    val settingsLessAi: String
    val settingsLessAiDesc: String
    val settingsAutostart: String
    val settingsRunInBackground: String
    val settingsRunInBackgroundDesc: String
    val settingsLightMode: String
    val settingsLightModeDesc: String
    val settingsLightModeActiveByGameMode: String
    val settingsAutoLightModeGameMode: String
    val settingsAutoLightModeGameModeDesc: String
    val settingsInterfaceLanguage: String
    val settingsClearCache: String
    val settingsStorage: String
    val storageTotalUsed: String
    val storageEmpty: String
    val storageScanning: String
    val storageRefresh: String
    val storageCategoryAudio: String
    val storageCategoryAudioDesc: String
    val storageCategoryPhotos: String
    val storageCategoryPhotosDesc: String
    val storageCategoryText: String
    val storageCategoryTextDesc: String
    val storageCategoryOther: String
    val storageCategoryOtherDesc: String
    val storageClearCategory: String
    val storageClearCache: String
    val storageClearCacheDesc: String
    val storageQuotaUsage: String
    val storageCategoryCleared: String
    val settingsOfflineMode: String
    val settingsOfflineModeDesc: String
    val cacheCleared: String
    val settingsAutoDownloadListened: String
    val settingsAutoDownloadListenedDesc: String
    val settingsDownloadSpeedLimit: String
    val settingsDownloadSpeedUnlimited: String
    fun formatDownloadSpeedLimit(kbps: Int): String
    val settingsParallelDownloads: String
    fun formatParallelDownloads(limit: Int): String
    val settingsAutoWaveDownloads: String
    val settingsAutoLikedDownloads: String
    val settingsOfflineReserveQuota: String
    val settingsOfflineReserveQuotaDesc: String
    fun formatOfflineReserveQuota(bytes: Long): String

    // Hotkeys
    fun hotkeyLabel(action: HotkeyAction): String
    val spaceKeyName: String

    // Collection & Playlists & Library
    val myPlaylists: String
    val favoriteAlbums: String
    val favoriteArtists: String
    val yourMonthTop: String
    val youLiked: String
    val noFavoriteArtists: String
    val podcastsAndBooks: String
    val moreInCollection: String
    val clipsTitle: String
    val booksTitle: String
    val podcastsTitle: String
    val kidsTitle: String
    val yourDislikes: String
    val collectionLoadFailed: String
    val pinnedToSidebar: String
    val unpinnedFromSidebar: String
    val pinUpdateFailed: String
    val albumAddedToCollection: String
    val albumRemovedFromCollection: String
    val albumLikeUpdateFailed: String
    val playlistAddedToCollection: String
    val playlistRemovedFromCollection: String
    val playlistLikeUpdateFailed: String
    fun artistAddedToCollection(name: String): String
    fun artistRemovedFromCollection(name: String): String
    val artistLikeUpdateFailed: String
    fun artistDisliked(name: String): String
    fun artistUndisliked(name: String): String
    val artistDislikeUpdateFailed: String
    fun addedToPlaylist(title: String): String
    val addToPlaylistFailed: String
    fun playlistCreated(title: String): String
    val createPlaylistFailed: String
    val playlistUpdated: String
    val playlistDeleted: String

    // Search
    val searchPlaceholder: String
    fun searchTitle(query: String): String
    val searchTabPopular: String
    val searchTabHistory: String
    val searchHistoryTitle: String
    val searchHistoryEmpty: String
    val searchRecentlySearched: String
    val searchNothingFound: String
    val searchNewPlaylists: String
    val searchCollections: String
    val tracks: String
    val albums: String
    val artists: String
    val playlists: String
    val tracksTitle: String
    val albumsTitle: String
    val artistsTitle: String
    val sortByRating: String
    val sortByTitle: String
    val sortByAlbum: String
    val chart: String
    val chartEmpty: String

    // Artist, List, Landing, History
    val artistLoadFailed: String
    val popularTracks: String
    val newRelease: String
    val popularReleases: String
    val compilations: String
    fun artistAlbumsTitle(name: String): String
    fun artistReleasesTitle(name: String): String
    val searchTrackPlaceholder: String
    val trackListFallback: String
    fun diskHeader(disk: Int): String
    fun tracksCount(count: Int): String
    val concertsForYou: String
    val concertsNotFound: String
    val continueListen: String
    val historyShort: String
    val recentlyPlayed: String
    val favoriteTracks: String
    val supportArtist: String
    val aboutArtist: String
    val supportWithDonation: String
    val supportAction: String
    val officialPages: String
    val historyEmpty: String
    val listeningSessionFallback: String
    val categoryFallback: String
    val topForYou: String
    val artistTracksTitle: String
    val artistTracksNotFound: String
    val artistTracksLoadFailed: String
    val chartLoadFailed: String
    val sectionLoadFailed: String
    val albumEmpty: String
    val albumLoadFailed: String
    val playlistEmpty: String
    val playlistLoadFailed: String
    val tracksLoadFailed: String
    val openPageFailed: String
    val openedInBrowser: String
    fun unknownList(target: String): String
    fun invalidPlaylistAddress(target: String): String

    // Offline downloads & Wave preview
    val offlineDownloads: String
    val offlineDownloadTrack: String
    val offlineDownloading: String
    val offlineRemoveTrack: String
    val offlineDownloadAll: String
    val downloadArtist: String
    val removeArtistFromDownloads: String
    val artistDownloadStarted: String
    val offlineStopDownload: String
    val offlineDownloadStoppedToast: String
    val offlineDownloaded: String
    val offlineClearAll: String
    val offlineEmpty: String
    val offlineSavedToast: String
    val offlineRemovedToast: String
    val offlineClearedToast: String
    val offlineDownloadFailed: String
    fun offlineBatchStarted(count: Int): String
    fun offlineBatchDone(count: Int): String
    val offlineHubTitle: String
    val offlineTracksTitle: String
    val offlineMoreTitle: String
    val offlinePlaylistsTitle: String
    val offlineAlbumsTitle: String
    val offlineArtistsTitle: String
    val offlineFilterMine: String
    val offlineFilterAuto: String
    val offlineFilterAll: String
    val offlinePlaylistTabCollected: String
    val offlinePlaylistTabLiked: String
    val offlineSortRecent: String
    val offlineSortByArtist: String
    val offlineSortAlpha: String
    val offlineSearchPlaceholder: String
    val offlineEmptyFilter: String
    val offlinePromptTitle: String
    val offlinePromptSubtitle: String
    val offlinePromptEnable: String
    fun tracksCountFormatted(count: Int): String
    fun albumsCountFormatted(count: Int): String
    fun offlineDurationFormatted(totalMs: Long): String

    // First-login onboarding
    fun onboardingWelcome(name: String): String
    val onboardingWelcomeDefault: String
    val onboardingSkip: String
    val onboardingFinish: String
    val onboardingLanguage: String
    val onboardingTheme: String
    val onboardingQuality: String
    val onboardingExtras: String

    // Offline room settings, share sheet & guest permissions
    val settingsOfflineRoom: String
    val settingsOfflineRoomSummaryDisabled: String
    val settingsOfflineRoomDesc: String
    val offlineRoomEnableTitle: String
    val offlineRoomEnableDesc: String
    val offlineRoomTransportTitle: String
    val offlineRoomTransportWifi: String
    val offlineRoomTransportBle: String
    val offlineRoomTransportRemote: String
    val offlineRoomTransportDesktopNote: String
    val offlineRoomPermissionsSectionTitle: String
    val offlineRoomPermPausePlay: String
    val offlineRoomPermSeek: String
    val offlineRoomPermSkip: String
    val offlineRoomPermQueue: String
    val offlineRoomPermModeAsk: String
    val offlineRoomPermModeAllow: String
    val offlineRoomPermModeDeny: String
    val offlineRoomBluetoothOffsetTitle: String
    val offlineRoomBluetoothOffsetDesc: String
    val offlineRoomOpenRoomTitle: String
    val offlineRoomCreateButton: String
    val offlineRoomJoinButton: String
    val offlineRoomJoinOverlayTitle: String
    val offlineRoomDisabledHint: String
    val offlineRoomOpenSettingsButton: String
    val offlineRoomOpenAppSettingsButton: String
    val offlineRoomProximityHostHint: String
    val shareOfflineRoomTitle: String
    val shareOfflineRoomSubtitleWifi: String
    val shareOfflineRoomSubtitleBle: String
    val shareOfflineRoomSubtitleRemote: String
    val offlineRoomRemoteCodeSectionTitle: String
    val offlineRoomRemoteCodePlaceholder: String
    val offlineRoomRemoteCodeJoinButton: String
    val offlineRoomRemoteCodeJoining: String
    val offlineRoomRemoteCodeLabel: String
    val offlineRoomRemoteCodeHint: String
    val shareLinkOptionTitle: String
    val shareLinkOptionSubtitle: String
    val offlineRoomTrackNotDownloadedToast: String
    val guestActionRequestSent: String
    val guestActionDeniedByHost: String
    val guestActionDeniedByPolicy: String
    val guestActionExpired: String
    val guestActionFailed: String
    val guestActionApproved: String
    val guestActionSingleTrackOnly: String
    val guestPlaybackControlledByHost: String
    val hostApprovalTitle: String
    val hostApprovalQueueCounter: String
    val hostApprovalYes: String
    val hostApprovalNo: String
    val guestActionLabelPlay: String
    val guestActionLabelPause: String
    val guestActionLabelSeek: String
    val guestActionLabelSkipNext: String
    val guestActionLabelSkipPrev: String
    val guestActionLabelPlayTrack: String
    val guestActionLabelPlayNext: String
    val guestActionLabelAppendQueue: String
    val guestActionLabelSelectQueue: String
    val offlineRoomCompatibilityLimitedMode: String
    val offlineRoomCompatibilityIncompatible: String
    val offlineRoomRestrictedFeaturesLabel: String
    val offlineRoomFeatureOnlineSync: String
    val offlineRoomFeatureDjSync: String
    val offlineRoomFeatureQueueSync: String
    val offlineRoomFeatureTransitions: String
    val offlineRoomFeatureGuestActions: String
    val offlineRoomFeatureCorePlayback: String
    val offlineRoomIncompatibleLocalTooOld: String
    val offlineRoomIncompatibleRemoteTooOld: String
    val offlineRoomIncompatibleMissingCore: String
    val offlineRoomGuestActionsUnsupportedToast: String

    // Account protection & non-Plus safe mode
    val protectionRateLimitTitle: String
    fun protectionRateLimitSubtitle(seconds: Long): String
    val protectionCaptchaTitle: String
    val protectionCaptchaSubtitle: String
    val protectionRestrictedTitle: String
    val protectionRestrictedSubtitle: String
    val protectionWaveShadowbanTitle: String
    val protectionWaveShadowbanSubtitle: String
    val protectionOpenYandex: String
    val protectionRetry: String
    val protectionSwitchOfflineMode: String
    val protectionSwitchOfflineWave: String
    val adSubstitutedError: String
    val settingsFreeAccountSafeModeTitle: String
    val settingsFreeAccountSafeModeDesc: String
    val settingsNetworkProxySharedIpWarning: String
    val qualityLosslessRequiresPlus: String
    val qualityLosslessRequiresPlusHint: String
    val autoDownloadsFreeAccountWarning: String

    // Cloud Sync (Ynison v2)
    val ynisonDevicesTitle: String
    val ynisonDevicesButtonDesc: String
    fun ynisonPlayingOnDevice(name: String): String
    val ynisonThisDevice: String
    val ynisonSwitchHere: String
    val ynisonSimultaneousTitle: String
    val ynisonSimultaneousDesc: String
    val ynisonSimultaneousKeepOnTransferTitle: String
    val ynisonSimultaneousKeepOnTransferDesc: String
    val ynisonSimultaneousBadge: String
    val ynisonTransferPlaybackHere: String
    val ynisonOtherDevices: String
    val ynisonNoOtherDevices: String
    val ynisonPrivateGroupHint: String
    val ynisonStatusConnected: String
    val ynisonStatusConnecting: String
    val ynisonStatusReconnecting: String
    val ynisonStatusDisconnected: String
    val ynisonStatusDisplaced: String
    val ynisonStatusV1Incompatible: String
    val ynisonStatusPausedByProtection: String
    val ynisonStatusUnauthorized: String
    val ynisonV1IncompatibleNotice: String
    val ynisonDisplacedNotice: String
    val ynisonPausedByProtectionNotice: String
    val ynisonUnauthorizedNotice: String
    val ynisonDisabledNotice: String
    val ynisonReconnect: String
    val ynisonRemoteVolume: String
    val cloudSyncSectionTitle: String
    val cloudSyncEnabledTitle: String
    val cloudSyncEnabledSubtitle: String
    val cloudSyncPrivateGroupTitle: String
    val cloudSyncPrivateGroupSubtitle: String
    val cloudSyncDeviceNameTitle: String
    val cloudSyncDeviceNamePlaceholder: String
    val cloudSyncReportPlaysTitle: String
    val cloudSyncReportPlaysSubtitle: String
    val cloudSyncStatusLabel: String
    val cloudSyncActiveDeviceLabel: String
    val cloudSyncDeviceIdLabel: String
    val cloudSyncOpenSettings: String

    // Notifications
    val settingsNotifications: String
    val settingsNotificationsSummaryDisabled: String
    fun settingsNotificationsSummaryEnabled(categoriesCount: Int): String
    val settingsNotificationsMainGroup: String
    val settingsNotificationsMasterTitle: String
    val settingsNotificationsMasterDesc: String
    val settingsNotificationsPermissionDeniedTitle: String
    val settingsNotificationsPermissionDeniedDesc: String
    val settingsNotificationsGrantPermission: String
    val settingsNotificationsIosSideloadTitle: String
    val settingsNotificationsIosSideloadDesc: String
    val settingsNotificationsCategoriesGroup: String
    val settingsNotifNewReleases: String
    val settingsNotifNewReleasesDesc: String
    val settingsNotifFavoriteArtistsOnly: String
    val settingsNotifFavoriteArtistsOnlyDesc: String
    val settingsNotifConcerts: String
    val settingsNotifConcertsDesc: String
    val settingsNotifPodcasts: String
    val settingsNotifPodcastsDesc: String
    val settingsNotifRecommendations: String
    val settingsNotifRecommendationsDesc: String
    val settingsNotificationsPlaybackGroup: String
    val settingsNotifTrackSwitch: String
    val settingsNotifTrackSwitchDesc: String
    val settingsNotificationsScheduleGroup: String
    val settingsNotificationsIntervalTitle: String
    fun settingsNotificationsIntervalOption(hours: Int): String
    val settingsNotificationsCheckNow: String
    val settingsNotificationsChecking: String
    val settingsNotificationsCheckNoEvents: String
    fun settingsNotificationsCheckFound(count: Int): String
    val settingsNotificationsCheckSeeded: String
    val settingsNotificationsCheckOffline: String
    val settingsNotificationsSendTest: String
    val settingsNotificationsTestTitle: String
    val settingsNotificationsTestBody: String
    val settingsNotificationsTestSent: String
    val settingsNotificationsTestFailed: String
    val settingsDevTools: String
    val settingsDevToolsNotifGroup: String
    val settingsDevToolsResetSeen: String
    val settingsDevToolsResetSeenDesc: String
    val settingsDevToolsResetSeenDone: String
    val settingsDevToolsOverridesGroup: String
    val settingsDevToolsForceNewYear: String
    val settingsDevToolsForceNewYearDesc: String
    val settingsDevToolsForceNewYearAuto: String
    val settingsDevToolsForceNewYearOn: String
    val settingsDevToolsForceNewYearOff: String
    val settingsDevToolsForcePlus: String
    val settingsDevToolsForcePlusDesc: String
    val settingsDevToolsPlusOn: String
    val settingsDevToolsPlusOff: String
    val settingsDevToolsPerfOverlay: String
    val settingsDevToolsPerfOverlayDesc: String
    val settingsDevToolsDisableBlur: String
    val settingsDevToolsDisableBlurDesc: String
    val settingsDevToolsFullscreenCoverSpin: String
    val settingsDevToolsFullscreenCoverSpinDesc: String
    val settingsDevToolsFullscreenCoverSpinAttachedControls: String
    val settingsDevToolsFullscreenCoverSpinAttachedControlsDesc: String
    val settingsDevNewFullscreenPlayer: String
    val settingsDevNewFullscreenPlayerDesc: String
    val tryNewFullscreenPlayer: String
    val switchToClassicFullscreenPlayer: String
    val switchToNewFullscreenPlayer: String
    val fsV2StageStyle: String
    val fsV2StageFluidGlass: String
    val fsV2StageCinematic: String
    val fsV2LyricsFullscreen: String
    val fsV2LyricsFullscreenDesc: String
    val lyricsSyncButton: String
    val lyricsSyncButtonWithSize: String
    fun lyricsSyncDownloading(percent: Int): String
    fun lyricsSyncInProgress(percent: Int): String
    val lyricsSyncFailed: String
    val lyricsSyncRetry: String
    val lyricsAutoSyncTitle: String
    val lyricsAutoSyncDesc: String
    val lyricsSyncModelTitle: String
    fun lyricsSyncModelReady(size: String): String
    val lyricsSyncModelMissing: String
    val lyricsSyncModelUnsupported: String
    val lyricsSyncModelDownload: String
    val lyricsSyncModelCancel: String
    val lyricsSyncModelDelete: String
    val fsV2AutoHideHud: String
    val fsV2AutoHideHudDesc: String
    val fsV2UpNext: String
    val fsV2TabQueue: String
    val fsV2TabInfo: String
    val fsV2TrackWave: String
    val fsV2NoLyrics: String
    val fsV2ArtistsSection: String
    val fsV2QuickActions: String
    val settingsDevToolsReopenOnboarding: String
    val settingsDevToolsSyncRelayUrlTitle: String
    val settingsDevToolsSyncRelayUrlDesc: String
    val settingsDevToolsSyncRelayApiKeyTitle: String
    val settingsDevToolsSyncRelayApiKeyDesc: String
    val settingsDevToolsSyncRelayApiKeyPlaceholder: String
    val settingsDevToolsSyncRelayReset: String
    val settingsDevToolsDiagnosticsGroup: String
    val settingsDevToolsResetCooldown: String
    val settingsDevToolsResetCooldownDesc: String
    val settingsDevToolsResetCooldownDone: String
    val settingsDevToolsReconnectYnison: String
    val settingsDevToolsReconnectYnisonDesc: String
    val settingsDevToolsClearCaches: String
    val settingsDevToolsClearCachesDesc: String
    val settingsDevToolsForceRefresh: String
    val settingsDevToolsForceRefreshDesc: String
    val notifTitleNewRelease: String
    val notifTitleConcert: String
    val notifTitlePodcast: String
    val notifTitleRecommendation: String
    val notifTitleSummary: String
    fun notifMoreItemsBody(count: Int): String

    // AI & on-device neural features
    val settingsAi: String
    val settingsAiSummaryNone: String
    fun settingsAiSummaryReady(count: Int, sizeFormatted: String): String
    val aiRuntimeHeaderTitle: String
    val aiRuntimeHeaderDesc: String
    val aiSectionLyricsSync: String
    val aiSectionTranslation: String
    val aiSectionDjMix: String
    val aiSectionKaraoke: String
    val aiSectionStorage: String
    val aiTranslateAutoTitle: String
    val aiTranslateAutoDesc: String
    val aiTranslateTargetTitle: String
    val aiTranslateTargetAuto: String
    val aiTranslateTargetRu: String
    val aiTranslateTargetEn: String
    val aiTranslateModelEnRuTitle: String
    val aiTranslateModelRuEnTitle: String
    val aiDjEnableTitle: String
    val aiDjEnableDesc: String
    val aiDjModelTitle: String
    val aiDjModelDesc: String
    val aiKaraokeDefaultVocalTitle: String
    val aiKaraokeDefaultVocalDesc: String
    val aiKaraokeModelTitle: String
    val aiKaraokeModelDesc: String
    fun aiModelReady(sizeFormatted: String): String
    fun aiModelNotDownloaded(sizeFormatted: String): String
    fun aiModelDownloading(percent: Int): String
    val aiModelDownload: String
    val aiModelCancel: String
    val aiModelDelete: String
    val aiModelUnsupported: String
    fun aiModelError(msg: String): String
    val aiClearCacheTitle: String
    fun aiClearCacheDesc(sizeFormatted: String): String
    val aiClearCacheAction: String
    val lyricsTranslateButton: String
    val lyricsTranslateHide: String
    fun lyricsTranslating(percent: Int): String
    val lyricsTranslateFailed: String
    val karaokeButton: String
    val karaokeActiveLabel: String
    fun karaokeSeparating(percent: Int): String
    val karaokeFailed: String
    fun karaokeVocalLevelLabel(percent: Int): String
    val djAiBadge: String
    val playerAiMenuTitle: String
    val playerAiOpenSettings: String
    val playerAiLineTranslateHint: String
    val lyricsTranslatingLine: String
    fun playerAiDjKeyLabel(key: String): String
}

fun stringsForLang(lang: String): AppStrings =
    if (lang.equals("en", ignoreCase = true)) EnStrings else RuStrings

private val WaveRuToEnMap: Map<String, String> = mapOf(
    "моя волна" to "My Vibe",
    "моя волна на двоих" to "My Vibe for Two",
    "моя волна по треку" to "My Vibe by track",
    "моя волна по альбому" to "My Vibe by album",
    "моя волна по плейлисту" to "My Vibe by playlist",
    "моя волна по исполнителю" to "My Vibe by artist",
    "под занятие" to "Activity",
    "занятие" to "Activity",
    "под настроение" to "Mood",
    "настроение" to "Mood",
    "характер" to "Character",
    "по характеру" to "By character",
    "по настроению" to "By mood",
    "по занятию" to "By activity",
    "по жанру" to "By genre",
    "по эпохе" to "By era",
    "по языку" to "By language",
    "по треку" to "By track",
    "по альбому" to "By album",
    "по плейлисту" to "By playlist",
    "по исполнителю" to "By artist",
    "язык" to "Language",
    "жанр" to "Genre",
    "эпоха" to "Era",
    "любое" to "Any",
    "любой" to "Any",
    "по умолчанию" to "Default",
    "любимое" to "Favorites",
    "незнакомое" to "Discover",
    "популярное" to "Popular",
    "новое" to "New",
    "новинки" to "New releases",
    "бодрое" to "Energetic",
    "весёлое" to "Happy",
    "веселое" to "Happy",
    "спокойное" to "Calm",
    "грустное" to "Sad",
    "романтичное" to "Romantic",
    "меланхоличное" to "Melancholic",
    "мрачное" to "Dark",
    "эпичное" to "Epic",
    "работаю" to "Working",
    "тренируюсь" to "Workout",
    "в дороге" to "Commuting",
    "отдыхаю" to "Relaxing",
    "засыпаю" to "Sleep",
    "просыпаюсь" to "Wake up",
    "вечеринка" to "Party",
    "бег" to "Running",
    "фокус" to "Focus",
    "учёба" to "Studying",
    "учеба" to "Studying",
    "за рулём" to "Driving",
    "за рулем" to "Driving",
    "готовлю" to "Cooking",
    "гуляю" to "Walking",
    "танцую" to "Dancing",
    "русский" to "Russian",
    "иностранный" to "Foreign",
    "без слов" to "Instrumental",
    "инструментальная" to "Instrumental",
)

fun localizeWaveText(text: String, lang: String): String {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return text
    if (!lang.equals("en", ignoreCase = true)) {
        if (trimmed.equals("My Vibe", ignoreCase = true)) return RuStrings.myWave
        return text
    }
    return WaveRuToEnMap[trimmed.lowercase()] ?: text
}

internal fun formatGroupedInt(value: Int, separator: Char): String {
    val negative = value < 0
    val digits = kotlin.math.abs(value.toLong()).toString()
    if (digits.length <= 3) return if (negative) "-$digits" else digits
    val sb = StringBuilder(digits.length + digits.length / 3 + 1)
    if (negative) sb.append('-')
    val firstGroup = digits.length % 3
    if (firstGroup > 0) {
        sb.append(digits, 0, firstGroup)
        if (firstGroup < digits.length) sb.append(separator)
    }
    var i = firstGroup
    while (i < digits.length) {
        if (i > firstGroup) sb.append(separator)
        sb.append(digits, i, i + 3)
        i += 3
    }
    return sb.toString()
}

val LocalStrings = staticCompositionLocalOf<AppStrings> { RuStrings }
