package com.yawave.app

import com.yawave.app.auth.AuthUiState
import com.yawave.app.network.ApiTarget
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountInfo
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.Album
import com.yawave.app.network.model.Artist
import com.yawave.app.network.model.ArtistFull
import com.yawave.app.network.model.Banner
import com.yawave.app.network.model.BlockDef
import com.yawave.app.network.model.Card
import com.yawave.app.network.model.ChartTrack
import com.yawave.app.network.model.DeviceCodeResponse
import com.yawave.app.network.model.HistoryDay
import com.yawave.app.network.model.HistoryGroup
import com.yawave.app.network.model.HistoryKind
import com.yawave.app.network.model.LBlock
import com.yawave.app.network.model.LCard
import com.yawave.app.network.model.LandingTab
import com.yawave.app.network.model.Lyrics
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.Pin
import com.yawave.app.network.model.Playlist
import com.yawave.app.network.model.PlusInfo
import com.yawave.app.network.model.RgbColor
import com.yawave.app.network.model.SearchLanding
import com.yawave.app.network.model.SearchResult
import com.yawave.app.network.model.Skeleton
import com.yawave.app.network.model.SyncLine
import com.yawave.app.network.model.TopArtist
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.TrackInfo
import com.yawave.app.network.model.UserCollection
import com.yawave.app.network.model.WAVE
import com.yawave.app.network.model.WaveSettingGroup
import com.yawave.app.network.model.WaveSettingOption
import com.yawave.app.network.model.WheelItem
import com.yawave.app.ui.i18n.AppStrings
import com.yawave.app.ui.i18n.stringsForLang
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.ArtistPageUiState
import com.yawave.app.ui.state.ChartUiState
import com.yawave.app.ui.state.CollectionSectionUiState
import com.yawave.app.ui.state.CollectionUiState
import com.yawave.app.ui.state.HistoryUiState
import com.yawave.app.ui.state.LandingPageUiState
import com.yawave.app.ui.state.ListPageUiState
import com.yawave.app.ui.state.MyArtistsUiState
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.state.SearchUiState
import com.yawave.app.ui.state.ThemeMode
import com.yawave.app.ui.state.TrackInfoPanelUiState
import com.yawave.app.ui.state.WaveUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Offline fixture factory for Xcode SwiftUI `#Preview` canvases.
 * Produces deterministic Kotlin models and a side-effect-free [AppStore]
 * without touching Keychain, network, or AVPlayer.
 */
object IosPreviewFixtures {

    fun sampleTracks(): List<Track> = listOf(
        Track(
            id = "preview-1",
            albumId = "album-101",
            title = "Ночной проспект",
            artists = "Сиреневый Эфир",
            artistList = listOf(Named(id = "artist-1", name = "Сиреневый Эфир")),
            durationMs = 214_000L,
            cover = null,
            explicit = false,
            lyrics = true,
            color = RgbColor(138, 92, 246),
            albumTitle = "Неоновые огни",
            year = 2025,
        ),
        Track(
            id = "preview-2",
            albumId = "album-102",
            title = "Midnight Glass",
            version = "Radio Edit",
            artists = "Kiro, Luna Wave",
            artistList = listOf(
                Named(id = "artist-2", name = "Kiro"),
                Named(id = "artist-3", name = "Luna Wave"),
            ),
            durationMs = 198_000L,
            cover = null,
            explicit = true,
            lyrics = true,
            color = RgbColor(56, 189, 248),
            albumTitle = "Refraction",
            year = 2024,
        ),
        Track(
            id = "preview-3",
            albumId = "album-103",
            title = "Тихий горизонт",
            artists = "Северная Станция",
            artistList = listOf(Named(id = "artist-4", name = "Северная Станция")),
            durationMs = 247_000L,
            cover = null,
            explicit = false,
            lyrics = false,
            color = RgbColor(244, 114, 182),
            albumTitle = "Зимний транзит",
            year = 2023,
        ),
        Track(
            id = "preview-4",
            albumId = "album-104",
            title = "Synthetic Pulse",
            version = "Club Mix",
            artists = "Neural Drift",
            artistList = listOf(Named(id = "artist-5", name = "Neural Drift")),
            durationMs = 183_000L,
            cover = null,
            explicit = true,
            lyrics = false,
            color = RgbColor(251, 146, 60),
            albumTitle = "Overdrive",
            year = 2025,
        ),
    )

    fun sampleLyrics(): Lyrics = Lyrics(
        synced = listOf(
            SyncLine(from = 0f, to = 18f, text = "Свет витрин отражается в стекле"),
            SyncLine(from = 18f, to = 42f, text = "Город засыпает на другой волне"),
            SyncLine(from = 42f, to = 64f, text = "Мы идём туда, где музыка не спит"),
            SyncLine(from = 64f, to = 92f, text = "И ночной проспект неоном вновь горит"),
            SyncLine(from = 92f, to = 124f, text = "Каждый ритм ведёт сквозь тишину и дождь"),
            SyncLine(from = 124f, to = 158f, text = "Если потерялся — по волне найдёшь"),
            SyncLine(from = 158f, to = 214f, text = "Свет витрин растает на рассвете дня"),
        ),
        source = "preview",
        text = listOf(
            "Свет витрин отражается в стекле",
            "Город засыпает на другой волне",
            "Мы идём туда, где музыка не спит",
            "И ночной проспект неоном вновь горит",
        ),
        writers = "Сиреневый Эфир",
    )

    fun sampleCards(): List<Card> = listOf(
        Card(
            title = "Неоновые огни",
            subtitle = "Сиреневый Эфир",
            year = "2025",
            covers = emptyList(),
            round = false,
            explicit = false,
            target = ApiTarget.album("album-101"),
            kind = "album",
        ),
        Card(
            title = "Refraction",
            subtitle = "Kiro, Luna Wave",
            year = "2024",
            covers = emptyList(),
            round = false,
            explicit = true,
            target = ApiTarget.album("album-102"),
            kind = "album",
        ),
        Card(
            title = "Сиреневый Эфир",
            subtitle = "Исполнитель",
            covers = emptyList(),
            round = true,
            explicit = false,
            target = ApiTarget.artist("artist-1"),
            kind = "artist",
        ),
        Card(
            title = "Мне нравится",
            subtitle = "128 треков",
            covers = emptyList(),
            round = false,
            explicit = false,
            target = "likes",
            kind = "playlist",
        ),
    )

    fun sampleAccountStatus(): AccountStatusResult = AccountStatusResult(
        account = AccountInfo(
            uid = 100500L,
            login = "yawave.preview",
            displayName = "YaWave Preview",
        ),
        plus = PlusInfo(hasPlus = true),
    )

    fun sampleAuthenticated(): AuthUiState.Authenticated =
        AuthUiState.Authenticated(accountStatus = sampleAccountStatus())

    fun sampleLoggedOut(
        isLoading: Boolean = false,
        withDeviceCode: Boolean = false,
        error: String? = null,
    ): AuthUiState.LoggedOut = AuthUiState.LoggedOut(
        isLoading = isLoading,
        error = error,
        deviceCode = if (withDeviceCode) {
            DeviceCodeResponse(
                deviceCode = "preview-device-code",
                userCode = "YW8K-42MX",
                verificationUrl = "https://ya.ru/device",
                interval = 5,
                expiresIn = 240,
            )
        } else {
            null
        },
    )

    fun strings(lang: String = "ru"): AppStrings = stringsForLang(lang)

    fun sampleUiState(
        isPlaying: Boolean = true,
        withTrack: Boolean = true,
        withLyrics: Boolean = true,
        positionSec: Float = 68f,
        lang: String = "ru",
    ): AppUiState {
        val tracks = sampleTracks()
        val s = stringsForLang(lang)
        val queue = if (withTrack) tracks else emptyList()
        val wheelItems = listOf(
            WheelItem(
                name = s.myWave,
                description = "Персональный поток",
                seeds = listOf(WAVE),
                color = RgbColor(138, 92, 246),
            ),
            WheelItem(
                name = "Бодрое",
                seeds = listOf("mood:energetic"),
                color = RgbColor(56, 189, 248),
            ),
            WheelItem(
                name = "Ночной драйв",
                seeds = listOf("activity:driving"),
                color = RgbColor(244, 114, 182),
            ),
            WheelItem(
                name = "Фокус",
                seeds = listOf("activity:work"),
                color = RgbColor(52, 211, 153),
            ),
        )
        val userPlaylists = listOf(
            Playlist(
                uid = "100500",
                kind = "1001",
                title = "Ночной синтвейв",
                owner = "YaWave Preview",
                trackCount = 42L,
            ),
            Playlist(
                uid = "100500",
                kind = "1002",
                title = "В дорогу",
                owner = "YaWave Preview",
                trackCount = 27L,
            ),
            Playlist(
                uid = "100500",
                kind = "1003",
                title = "Фокус и код",
                owner = "YaWave Preview",
                trackCount = 35L,
            ),
        )
        val sampleAlbums = listOf(
            Album(id = "album-101", title = "Неоновые огни", artists = "Сиреневый Эфир", year = 2025),
            Album(id = "album-102", title = "Refraction", artists = "Kiro, Luna Wave", year = 2024),
            Album(id = "album-103", title = "Зимний транзит", artists = "Северная Станция", year = 2023),
        )
        val sampleArtists = listOf(
            Artist(id = "artist-1", name = "Сиреневый Эфир", color = RgbColor(138, 92, 246)),
            Artist(id = "artist-2", name = "Kiro", color = RgbColor(56, 189, 248)),
            Artist(id = "artist-4", name = "Северная Станция", color = RgbColor(244, 114, 182)),
        )
        val waveSettingGroups = listOf(
            WaveSettingGroup(
                name = "По занятию",
                options = listOf(
                    WaveSettingOption(name = "Любое", seed = "", any = true),
                    WaveSettingOption(name = "Работаю", seed = "activity:work"),
                    WaveSettingOption(name = "В дороге", seed = "activity:driving"),
                    WaveSettingOption(name = "Тренируюсь", seed = "activity:workout"),
                ),
            ),
            WaveSettingGroup(
                name = "По настроению",
                options = listOf(
                    WaveSettingOption(name = "Любое", seed = "", any = true),
                    WaveSettingOption(name = "Бодрое", seed = "mood:energetic"),
                    WaveSettingOption(name = "Спокойное", seed = "mood:calm"),
                    WaveSettingOption(name = "Грустное", seed = "mood:sad"),
                ),
            ),
            WaveSettingGroup(
                name = "По характеру",
                options = listOf(
                    WaveSettingOption(name = "Любимое", seed = "diversity:favorite"),
                    WaveSettingOption(name = "Незнакомое", seed = "diversity:discover"),
                    WaveSettingOption(name = "Популярное", seed = "diversity:popular"),
                ),
            ),
        )
        val trendsBlocks = mapOf(
            "banner-1" to LBlock(
                banner = Banner(
                    title = "Новые релизы пятницы",
                    subtitle = "Главные премьеры недели в одном плейлисте",
                    button = s.listen,
                    buttonBg = RgbColor(138, 92, 246),
                    buttonFg = RgbColor(255, 255, 255),
                ),
                target = ApiTarget.playlist("100500", "1001"),
            ),
            "waves-1" to LBlock(
                cards = listOf(
                    LCard(title = "Ночной драйв", subtitle = "Энергичный поток", bg = RgbColor(99, 102, 241), target = "station:activity:driving"),
                    LCard(title = "Глубокий фокус", subtitle = "Без слов", bg = RgbColor(16, 185, 129), target = "station:activity:work"),
                    LCard(title = "Вечерний чилл", subtitle = "Спокойный ритм", bg = RgbColor(236, 72, 153), target = "station:mood:calm"),
                ),
            ),
            "tracks-1" to LBlock(
                tracks = tracks,
                target = "chart",
            ),
            "releases-1" to LBlock(
                cards = listOf(
                    LCard(title = "Неоновые огни", subtitle = "Сиреневый Эфир", target = ApiTarget.album("album-101")),
                    LCard(title = "Refraction", subtitle = "Kiro, Luna Wave", explicit = true, target = ApiTarget.album("album-102")),
                    LCard(title = "Зимний транзит", subtitle = "Северная Станция", target = ApiTarget.album("album-103")),
                ),
            ),
        )
        val trendsSkeleton = Skeleton(
            title = s.navTrends,
            head = listOf(
                BlockDef(id = "banner-1", kind = "SPECIAL_BANNER", title = "", desc = ""),
            ),
            tabs = listOf(
                LandingTab(
                    title = "Главное",
                    blocks = listOf(
                        BlockDef(id = "waves-1", kind = "WAVES", title = "Волны по настроению", desc = ""),
                        BlockDef(id = "tracks-1", kind = "CHART", title = s.chart, desc = "Популярное сейчас", more = true, moreTarget = "chart"),
                        BlockDef(id = "releases-1", kind = "NEW_RELEASES", title = "Новые релизы", desc = "", more = true),
                    ),
                ),
                LandingTab(
                    title = "Новинки",
                    blocks = listOf(
                        BlockDef(id = "releases-1", kind = "NEW_RELEASES", title = "Свежие альбомы", desc = ""),
                    ),
                ),
            ),
            inline = trendsBlocks,
        )
        val sampleChartTracks = tracks.mapIndexed { idx, track ->
            ChartTrack(
                track = track,
                position = idx + 1,
                progress = when (idx) {
                    0 -> "up"
                    1 -> "same"
                    2 -> "new"
                    else -> "down"
                },
            )
        }
        val searchLanding = SearchLanding(
            suggestions = listOf("Синтвейв", "Ночной проспект", "Kiro", "Инди-поп", "Лоуфай"),
            mixes = sampleCards(),
            newPlaylists = sampleCards().reversed(),
            chart = sampleChartTracks,
            history = sampleCards().take(2),
        )
        val sampleArtistFull = ArtistFull(
            id = "artist-1",
            name = "Сиреневый Эфир",
            color = RgbColor(138, 92, 246),
            listeners = 482_900L,
            popular = tracks,
            familiarTracks = 18L,
            familiarAlbums = 3L,
            studio = sampleCards().filter { it.kind == "album" },
            albums = sampleCards().filter { it.kind == "album" }.reversed(),
            playlists = sampleCards().filter { it.kind == "playlist" },
            compilations = sampleCards().take(2),
            similar = listOf(
                Card(title = "Kiro", round = true, target = ApiTarget.artist("artist-2"), kind = "artist"),
                Card(title = "Северная Станция", round = true, target = ApiTarget.artist("artist-4"), kind = "artist"),
                Card(title = "Neural Drift", round = true, target = ApiTarget.artist("artist-5"), kind = "artist"),
            ),
            release = Card(
                title = "Неоновые огни",
                subtitle = "Сиреневый Эфир",
                year = "2025",
                target = ApiTarget.album("album-101"),
                kind = "album",
            ),
        )
        val sampleHistoryDays = listOf(
            HistoryDay(
                date = "Сегодня",
                groups = listOf(
                    HistoryGroup(
                        kind = HistoryKind.Wave,
                        target = "station:$WAVE",
                        title = s.myWave,
                        subtitle = "Бодрое",
                        tracks = tracks.take(2),
                    ),
                    HistoryGroup(
                        kind = HistoryKind.Album,
                        target = ApiTarget.album("album-101"),
                        title = "Неоновые огни",
                        subtitle = "Сиреневый Эфир",
                        tracks = tracks.drop(2),
                    ),
                ),
            ),
            HistoryDay(
                date = "Вчера",
                groups = listOf(
                    HistoryGroup(
                        kind = HistoryKind.Playlist,
                        target = ApiTarget.playlist("100500", "1001"),
                        title = "Ночной синтвейв",
                        subtitle = "YaWave Preview",
                        tracks = tracks,
                    ),
                ),
            ),
        )
        return AppUiState(
            darkTheme = true,
            themeMode = ThemeMode.Dark,
            lang = lang,
            uid = "100500",
            accountName = "YaWave Preview",
            accountLogin = "yawave.preview",
            hasPlus = true,
            pins = listOf(
                Pin(title = s.likesTitle, subtitle = "128", target = "likes"),
                Pin(title = "Ночной синтвейв", subtitle = "42", target = ApiTarget.playlist("100500", "1001")),
                Pin(title = "Сиреневый Эфир", subtitle = s.artist, round = true, target = ApiTarget.artist("artist-1")),
            ),
            likedTrackIds = setOf("preview-1", "preview-3"),
            likedAlbumIds = setOf("album-101"),
            likedArtistIds = setOf("artist-1"),
            sloplessAiTrackIds = setOf("preview-4"),
            userPlaylists = userPlaylists,
            player = PlayerUiState(
                queue = queue,
                index = if (queue.isNotEmpty()) 0 else -1,
                isPlaying = isPlaying && queue.isNotEmpty(),
                positionSec = if (queue.isNotEmpty()) positionSec else 0f,
                formatLabel = if (queue.isNotEmpty()) "FLAC" else "",
                lyrics = if (withTrack && withLyrics) sampleLyrics() else null,
                similarTracks = if (withTrack) tracks.drop(1) else emptyList(),
                sourceTitle = s.myWave,
                sourceHeader = s.navWave,
                sourceTarget = WAVE,
                isWaveQueue = true,
            ),
            wave = WaveUiState(
                wheel = wheelItems,
                selectedWheelIndex = 0,
                settingGroups = waveSettingGroups,
                selectedSettings = setOf("mood:energetic"),
                activeStation = WAVE,
                tracks = tracks,
            ),
            collection = CollectionUiState(
                data = UserCollection(
                    likesCount = 128L,
                    likesPreview = tracks,
                    topArtists = sampleArtists.mapIndexed { idx, artist ->
                        TopArtist(artist = artist, seconds = (3600L * (3 - idx)), position = idx + 1, progress = "up")
                    },
                    playlistTabs = listOf(
                        s.myPlaylists to userPlaylists,
                        s.youLiked to userPlaylists.reversed(),
                    ),
                    albumTabs = listOf(
                        s.favoriteAlbums to sampleAlbums,
                    ),
                ),
            ),
            collectionSection = CollectionSectionUiState(
                block = "playlists",
                title = s.myPlaylists,
                tabs = listOf(
                    s.myPlaylists to sampleCards(),
                    s.youLiked to sampleCards().reversed(),
                ),
                selectedTab = 0,
            ),
            search = SearchUiState(
                landing = searchLanding,
                historyTracks = tracks.take(2),
                historyCards = sampleCards().take(2),
                suggestions = listOf("Ночной проспект", "Ночной драйв", "Сиреневый Эфир"),
                result = SearchResult(
                    tracks = tracks,
                    artists = sampleArtists,
                    albums = sampleAlbums,
                    playlists = userPlaylists,
                ),
            ),
            listPage = ListPageUiState(
                target = ApiTarget.playlist("100500", "1001"),
                title = "Ночной синтвейв",
                subtitle = "YaWave Preview · 4 трека",
                tracks = tracks,
                playlist = userPlaylists.first(),
                isOwnPlaylist = true,
            ),
            artistPage = ArtistPageUiState(
                id = "artist-1",
                data = sampleArtistFull,
            ),
            myArtists = MyArtistsUiState(
                artists = sampleArtists,
            ),
            landings = mapOf(
                "main" to LandingPageUiState(
                    skeletonId = "main",
                    skeleton = trendsSkeleton,
                    blocks = trendsBlocks,
                ),
                "concerts" to LandingPageUiState(
                    skeletonId = "concerts",
                    skeleton = Skeleton(title = s.navConcerts),
                ),
                "non_music" to LandingPageUiState(
                    skeletonId = "non_music",
                    skeleton = Skeleton(title = s.navNonMusic),
                ),
            ),
            history = HistoryUiState(
                days = sampleHistoryDays,
                selectedDayIndex = 0,
            ),
            chart = ChartUiState(
                tracks = sampleChartTracks,
            ),
        )
    }

    fun sampleTrackAboutModal(): ActiveModal.TrackAbout = ActiveModal.TrackAbout(
        track = sampleTracks().first(),
        info = TrackInfo(
            shortDescription = "Атмосферный синтвейв-трек о ночных огнях мегаполиса.",
            albumId = "album-101",
            albumTitle = "Неоновые огни",
        ),
        credits = listOf(
            "Автор музыки" to "Сиреневый Эфир",
            "Продюсер" to "Kiro",
            "Лейбл" to "YaWave Records",
        ),
        loading = false,
    )

    fun sampleTrackInfoPanel(): TrackInfoPanelUiState {
        val tracks = sampleTracks()
        return TrackInfoPanelUiState(
            track = tracks.first(),
            album = Album(id = "album-101", title = "Неоновые огни", artists = "Сиреневый Эфир", year = 2025),
            albumTrackCount = 10,
            lyrics = sampleLyrics(),
            similarTracks = tracks.drop(1),
            info = TrackInfo(
                shortDescription = "Атмосферный синтвейв-трек о ночных огнях мегаполиса.",
                albumId = "album-101",
                albumTitle = "Неоновые огни",
            ),
            credits = listOf(
                "Автор музыки" to "Сиреневый Эфир",
                "Продюсер" to "Kiro",
            ),
            loading = false,
        )
    }

    fun createPreviewStore(initialState: AppUiState): AppStore {
        val scope = CoroutineScope(SupervisorJob().apply { cancel() } + Dispatchers.Main.immediate)
        val store = AppStore(
            api = YaMusicApi(),
            scope = scope,
            initialAccount = sampleAccountStatus(),
            audioPlayer = null,
            settingsStorage = null,
        )
        store._state.value = initialState
        return store
    }
}
