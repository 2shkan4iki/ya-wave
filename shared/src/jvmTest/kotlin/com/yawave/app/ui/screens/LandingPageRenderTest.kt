package com.yawave.app.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Banner
import com.yawave.app.network.model.BlockDef
import com.yawave.app.network.model.LBlock
import com.yawave.app.network.model.LCard
import com.yawave.app.network.model.LandingTab
import com.yawave.app.network.model.RgbColor
import com.yawave.app.network.model.Skeleton
import com.yawave.app.network.model.Track
import com.yawave.app.ui.assets.LocalSpriteSheet
import com.yawave.app.ui.assets.PlatformAssetStorage
import com.yawave.app.ui.assets.SpriteSheet
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.LandingPageUiState
import com.yawave.app.ui.theme.YaWaveTheme
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

@OptIn(ExperimentalComposeUiApi::class)
class LandingPageRenderTest {

    private fun loadRealSprite(): SpriteSheet? =
        PlatformAssetStorage.readFromLocalBundle("app/icons/sprite.svg")
            ?.decodeToString()
            ?.let(::SpriteSheet)

    private fun dummyApi(): YaMusicApi = YaMusicApi(
        HttpClient(
            MockEngine {
                respond("""{"result":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            },
        ),
    )

    private fun sampleTracks(count: Int): List<Track> = (1..count).map { idx ->
        Track(
            id = "t$idx",
            title = "Трек $idx",
            artists = "Артист $idx",
            durationMs = (120 + idx * 10) * 1000L,
            explicit = idx % 2 == 0,
        )
    }

    private fun buildMainLandingState(selectedTab: Int): AppUiState {
        val forYouBlocks = listOf(
            BlockDef(id = "lh", kind = "LIKES_AND_HISTORY", title = "", desc = ""),
            BlockDef(id = "ai_set", kind = "SETS_BY_WAVES", title = "Свели в AI-сет", desc = ""),
            BlockDef(id = "new_rel", kind = "NEW_RELEASES", title = "Новые релизы", desc = "", more = true),
            BlockDef(id = "waves", kind = "WAVES", title = "Больше открытий", desc = ""),
            BlockDef(id = "in_style", kind = "IN_STYLE", title = "В стиле", desc = ""),
            BlockDef(id = "concerts", kind = "CONCERTS_PERSONAL", title = "Концерты для вас", desc = ""),
            BlockDef(id = "premiere", kind = "SMART_OPEN_PLAYLIST", title = "Премьера", desc = "Лучшие новые треки для вас"),
            BlockDef(id = "donations", kind = "DONATIONS", title = "Поддержите донатом", desc = ""),
        )
        val trendsBlocks = listOf(
            BlockDef(id = "mixes", kind = "MIXES", title = "Подборки музыки", desc = "", more = true),
            BlockDef(id = "month_alb", kind = "EDITORIAL_NEW_RELEASES", title = "Альбомы месяца", desc = "", more = true),
            BlockDef(id = "ny_pl", kind = "PLAYLISTS", title = "Новогодние плейлисты", desc = "", more = true),
            BlockDef(id = "promo", kind = "SPECIAL", title = "Рас-па-ко-ва-но!", desc = ""),
            BlockDef(id = "top100", kind = "OPEN_PLAYLIST", title = "Топ-100 треков 2026", desc = "Самые прослушиваемые треки года"),
            BlockDef(id = "chart", kind = "CHART_TRACKS", title = "Чарт", desc = "", more = true, moreTarget = "chart"),
        )
        val skeleton = Skeleton(
            title = "Для вас и Тренды",
            tabs = listOf(
                LandingTab(
                    title = "Для вас",
                    subtitle = "TOLY SUMMER, xtrace",
                    covers = listOf("avatars.yandex.net/a1/%%", "avatars.yandex.net/a2/%%"),
                    blocks = forYouBlocks,
                ),
                LandingTab(
                    title = "Тренды",
                    subtitle = "YASMI, Scally Milano",
                    covers = listOf("avatars.yandex.net/b1/%%", "avatars.yandex.net/b2/%%"),
                    blocks = trendsBlocks,
                ),
            ),
            selected = selectedTab,
        )
        val blocks = mapOf(
            "lh" to LBlock(
                cards = listOf(
                    LCard(title = "Мне нравится", subtitle = "1 564 трека", target = "likes"),
                    LCard(
                        title = "История",
                        subtitle = "5opka, MellSher, катя милтей",
                        covers = listOf("", "avatars.yandex.net/h1/%%", "avatars.yandex.net/h2/%%"),
                        target = "history",
                    ),
                ),
            ),
            "ai_set" to LBlock(
                tabs = listOf(
                    Triple(
                        "топ",
                        null,
                        listOf(
                            LCard(
                                title = "Энергичное",
                                extra = "Сет Моей волны под настроение",
                                bg = RgbColor(125, 118, 178),
                                target = "station:mood:energetic",
                            ),
                            LCard(
                                title = "Просыпаюсь",
                                extra = "Сет Моей волны под занятие",
                                bg = RgbColor(186, 146, 78),
                                target = "station:activity:wakeup",
                            ),
                        ),
                    ),
                    Triple("по жанру", null, listOf(LCard(title = "Русский рэп", extra = "Сет Моей волны по жанру", target = "station:genre:rusrap"))),
                ),
            ),
            "new_rel" to LBlock(
                cards = listOf(
                    LCard(
                        title = "Маркиз и графиня",
                        subtitle = "TOLY SUMMER",
                        sub2 = "сингл • 8 декабря",
                        covers = listOf("avatars.yandex.net/r1/%%", "avatars.yandex.net/al1/%%"),
                        bg = RgbColor(110, 92, 74),
                        target = "album:101",
                    ),
                    LCard(
                        title = "может быть",
                        subtitle = "xtrace, LIL KRIN",
                        sub2 = "сингл • 4 декабря",
                        covers = listOf("avatars.yandex.net/r2/%%", "avatars.yandex.net/al2/%%"),
                        explicit = true,
                        bg = RgbColor(145, 195, 235),
                        target = "album:102",
                    ),
                ),
            ),
            "waves" to LBlock(
                tabs = listOf(
                    Triple(
                        "топ",
                        null,
                        listOf(
                            LCard(title = "Бег", extra = "Моя волна под занятие", bg = RgbColor(102, 96, 168), target = "station:activity:run"),
                            LCard(title = "Русский рэп", extra = "Моя волна по жанру", bg = RgbColor(64, 170, 128), target = "station:genre:rusrap"),
                        ),
                    ),
                    Triple("по языку", null, emptyList()),
                ),
            ),
            "in_style" to LBlock(
                tabs = listOf(
                    Triple(
                        "Мэйби Бэйби",
                        "avatars.yandex.net/art1/%%",
                        listOf(
                            LCard(title = "Светлячки", subtitle = "нексюша", sub2 = "Сингл", target = "album:201"),
                            LCard(title = "Ювелирка", subtitle = "Swaggy G", sub2 = "Сингл", explicit = true, target = "album:202"),
                        ),
                    ),
                    Triple("Sqwore", "avatars.yandex.net/art2/%%", listOf(LCard(title = "SUPER PUPER NOVA", subtitle = "5opka, MellSher", target = "album:203"))),
                ),
            ),
            "concerts" to LBlock(
                cards = listOf(
                    LCard(title = "CMH", subtitle = "Концерт • 16+", sub2 = "Чебоксары", date = Triple("мар", "26", "пт"), target = "concert:1"),
                    LCard(title = "Сова", subtitle = "Концерт • 12+", sub2 = "Чебоксары", date = null, target = "concert:2"),
                ),
            ),
            "premiere" to LBlock(
                tracks = sampleTracks(10),
                cover = "avatars.yandex.net/prem/%%",
                target = "playlist:yamusic-new:1",
            ),
            "donations" to LBlock(
                cards = listOf(
                    LCard(title = "Sqwore", subtitle = "На вдохновение", round = true, target = "url:https://tips.yandex.ru/1"),
                    LCard(title = "MellSher", subtitle = "На сведение и мастеринг альбома", round = true, target = "url:https://tips.yandex.ru/2"),
                ),
            ),
            "mixes" to LBlock(
                cards = listOf(
                    LCard(title = "Новый год", bg = RgbColor(220, 180, 60), target = "tag:newyear"),
                    LCard(title = "Альбомы с комментариями", bg = RgbColor(180, 180, 180), target = "tag:commentary"),
                ),
            ),
            "month_alb" to LBlock(
                cards = listOf(
                    LCard(title = "OR WHAT", subtitle = "YASMI", sub2 = "альбом • 4 декабря", explicit = true, bg = RgbColor(72, 72, 72), target = "album:301"),
                ),
            ),
            "ny_pl" to LBlock(
                cards = listOf(
                    LCard(title = "От Санта-Клауса", likes = 219691L, target = "playlist:music-blog:1"),
                    LCard(title = "От Деда Мороза", likes = 132751L, target = "playlist:music-blog:2"),
                ),
            ),
            "promo" to LBlock(
                banner = Banner(
                    title = "Рас-па-ко-ва-но!",
                    subtitle = "Все, кого наградили на премии «Распаковка 2026»",
                    button = "Узнать имена",
                    image = "avatars.yandex.net/get-music-feed-promotion/promo/%%",
                    buttonBg = RgbColor(255, 240, 0),
                    buttonFg = RgbColor(0, 0, 0),
                    url = "https://music.yandex.ru/promo",
                ),
            ),
            "top100" to LBlock(
                tracks = sampleTracks(8),
                cover = "avatars.yandex.net/top100/%%",
                target = "playlist:music-blog:100",
            ),
            "chart" to LBlock(
                tracks = sampleTracks(8),
                chart = listOf(1 to 1, 2 to 1, 3 to 2, 4 to 3, 5 to 3, 6 to 1, 7 to 2, 8 to 4),
                target = "chart",
            ),
        )
        return AppUiState(
            landings = mapOf(
                "main" to LandingPageUiState(
                    skeletonId = "main",
                    skeleton = skeleton,
                    blocks = blocks,
                    selectedTab = selectedTab,
                    loading = false,
                ),
            ),
        )
    }

    @Test
    fun landingPageRendersForYouAndTrendsTabsInWideAndNarrowLayouts() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)

        val configs = listOf(
            Triple(0, 1280 to 900, false),
            Triple(0, 420 to 800, true),
            Triple(1, 1280 to 900, false),
            Triple(1, 420 to 800, true),
        )
        for ((tab, dims, narrow) in configs) {
            val state = buildMainLandingState(selectedTab = tab)
            val scene = ImageComposeScene(width = dims.first, height = dims.second, density = Density(1f)) {
                YaWaveTheme(dark = true) {
                    CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                        LandingPage(
                            skeletonId = "main",
                            fallbackTitle = "Для вас и Тренды",
                            state = state,
                            store = store,
                            narrow = narrow,
                        )
                    }
                }
            }
            try {
                val img = scene.render()
                assertEquals(dims.first, img.width)
                assertEquals(dims.second, img.height)
            } finally {
                scene.close()
            }
        }

        // Also render light theme and error/loading states
        val errorState = AppUiState(
            landings = mapOf(
                "main" to LandingPageUiState(skeletonId = "main", loading = false, error = "Ошибка сети"),
            ),
        )
        val lightScene = ImageComposeScene(width = 960, height = 640, density = Density(1f)) {
            YaWaveTheme(dark = false) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    LandingPage(
                        skeletonId = "main",
                        fallbackTitle = "Для вас и Тренды",
                        state = errorState,
                        store = store,
                        narrow = false,
                    )
                }
            }
        }
        try {
            val img = lightScene.render()
            assertEquals(960, img.width)
            assertEquals(640, img.height)
        } finally {
            lightScene.close()
        }

        scope.cancel()
        api.close()
    }

    @Test
    fun specialBannerAlwaysRendersWhiteTextAndAccentButton() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)

        val def = BlockDef(id = "rzt", kind = "SPECIAL", title = "Музыка объединяет", desc = "")
        val block = LBlock(
            banner = Banner(
                title = "Музыка объединяет",
                subtitle = "С «РЗТ» мы сделали её поводом для разговора",
                button = "Подробнее",
                // API-supplied black text and blue button must be overridden by white text & primary lilac button
                text = RgbColor(0, 0, 0),
                buttonBg = RgbColor(45, 127, 163),
                buttonFg = RgbColor(255, 255, 255),
                url = "https://music.yandex.ru/promo/rzt",
            ),
        )
        val scene = ImageComposeScene(width = 800, height = 220, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    SpecialBannerBlock(def = def, block = block, store = store, narrow = false)
                }
            }
        }
        try {
            val img = scene.render()
            val bmp = org.jetbrains.skia.Bitmap.makeFromImage(img)
            var lilacPixels = 0
            var whiteTextPixels = 0
            var blueButtonPixels = 0
            for (y in 0 until bmp.height) {
                for (x in 0 until bmp.width) {
                    val argb = bmp.getColor(x, y)
                    val r = (argb shr 16) and 0xFF
                    val g = (argb shr 8) and 0xFF
                    val b = argb and 0xFF
                    if (r in 130..180 && g in 85..135 && b > 220) lilacPixels++
                    if (r > 220 && g > 220 && b > 220) whiteTextPixels++
                    if (r in 30..70 && g in 105..150 && b in 140..190) blueButtonPixels++
                }
            }
            assertTrue(lilacPixels > 1000, "Expected lilac CTA button pixels, got $lilacPixels")
            assertTrue(whiteTextPixels > 200, "Expected white text pixels on dark banner, got $whiteTextPixels")
            assertEquals(0, blueButtonPixels, "Expected no blue API button pixels, got $blueButtonPixels")
        } finally {
            scene.close()
        }

        // Light theme must also keep white text and lilac button on the dark promo banner
        val lightScene = ImageComposeScene(width = 800, height = 220, density = Density(1f)) {
            YaWaveTheme(dark = false) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    SpecialBannerBlock(def = def, block = block, store = store, narrow = false)
                }
            }
        }
        try {
            val img = lightScene.render()
            val bmp = org.jetbrains.skia.Bitmap.makeFromImage(img)
            var lilacPixels = 0
            var whiteTextPixels = 0
            var blueButtonPixels = 0
            for (y in 0 until bmp.height) {
                for (x in 0 until bmp.width) {
                    val argb = bmp.getColor(x, y)
                    val r = (argb shr 16) and 0xFF
                    val g = (argb shr 8) and 0xFF
                    val b = argb and 0xFF
                    if (r in 105..160 && g in 60..110 && b > 205) lilacPixels++
                    if (r > 220 && g > 220 && b > 220) whiteTextPixels++
                    if (r in 30..70 && g in 105..150 && b in 140..190) blueButtonPixels++
                }
            }
            assertTrue(lilacPixels > 1000, "Expected lilac CTA button pixels in light theme, got $lilacPixels")
            assertTrue(whiteTextPixels > 200, "Expected white text pixels in light theme, got $whiteTextPixels")
            assertEquals(0, blueButtonPixels, "Expected no blue API button pixels in light theme, got $blueButtonPixels")
        } finally {
            lightScene.close()
            scope.cancel()
            api.close()
        }
    }

    @Test
    fun wavePillCardRendersAt64dpHeightWithOriginalColors() {
        val sprite = loadRealSprite()
        val card = LCard(
            title = "Энергичное",
            extra = "Сет Моей волны под настроение",
            bg = RgbColor(125, 118, 178),
            fg = RgbColor(216, 212, 255),
            target = "station:mood:energetic",
        )
        val scene = ImageComposeScene(width = 360, height = 80, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    WavePillCard(card = card, narrow = false, onClick = {})
                }
            }
        }
        try {
            val img = scene.render()
            val bmp = org.jetbrains.skia.Bitmap.makeFromImage(img)
            // Pixel at y=68 should be outside the 64dp card (transparent / untouched)
            val belowCardAlpha = (bmp.getColor(160, 68) ushr 24) and 0xFF
            assertEquals(0, belowCardAlpha, "Expected WavePillCard height to be 64dp (nothing rendered at y=68)")
            // Pixel inside card at (20, 32) should match card.bg (125, 118, 178)
            val inside = bmp.getColor(20, 32)
            assertEquals(125, (inside shr 16) and 0xFF)
            assertEquals(118, (inside shr 8) and 0xFF)
            assertEquals(178, inside and 0xFF)
        } finally {
            scene.close()
        }
    }

    @Test
    fun wavePillCardNeuroUsesFgColorForPlayIconAndTitle() {
        val sprite = loadRealSprite()
        val neuroCard = LCard(
            title = "Спокойствие",
            bg = RgbColor(255, 255, 255),
            fg = RgbColor(17, 17, 17),
            target = "station:neuro:calm",
        )
        val scene = ImageComposeScene(width = 360, height = 80, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    WavePillCard(card = neuroCard, narrow = false, isNeuro = true, onClick = {})
                }
            }
        }
        try {
            val img = scene.render()
            val bmp = org.jetbrains.skia.Bitmap.makeFromImage(img)
            var darkIconOrTextPixels = 0
            for (y in 18..48) {
                for (x in 50..270) {
                    val argb = bmp.getColor(x, y)
                    val r = (argb shr 16) and 0xFF
                    val g = (argb shr 8) and 0xFF
                    val b = argb and 0xFF
                    if (r < 80 && g < 80 && b < 80) darkIconOrTextPixels++
                }
            }
            assertTrue(
                darkIconOrTextPixels > 250,
                "Expected dark fg pixels for both play icon and title on light NEUROMUSIC card, got $darkIconOrTextPixels",
            )
            val belowCardAlpha = (bmp.getColor(160, 68) ushr 24) and 0xFF
            assertEquals(0, belowCardAlpha)
        } finally {
            scene.close()
        }
    }

    @Test
    fun wavePillCardNarrowRendersAt276x64dpWithLongTitle() {
        val sprite = loadRealSprite()
        val card = LCard(
            title = "Бег в лёгком темпе и очень длинное название",
            extra = "Сет Моей волны под занятие",
            bg = RgbColor(156, 118, 66),
            fg = RgbColor(255, 240, 210),
            target = "station:activity:run",
        )
        val scene = ImageComposeScene(width = 320, height = 80, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    WavePillCard(card = card, narrow = true, onClick = {})
                }
            }
        }
        try {
            val img = scene.render()
            val bmp = org.jetbrains.skia.Bitmap.makeFromImage(img)
            assertEquals(0, (bmp.getColor(280, 32) ushr 24) and 0xFF, "Expected narrow WavePillCard width 276dp")
            assertEquals(0, (bmp.getColor(120, 68) ushr 24) and 0xFF, "Expected narrow WavePillCard height 64dp")
            assertTrue(((bmp.getColor(20, 32) ushr 24) and 0xFF) == 255, "Expected opaque card fill inside 276x64dp")
        } finally {
            scene.close()
        }
    }

    @Test
    fun newReleaseCardArtistNameIsNotClippedByCircleMask() {
        val sprite = loadRealSprite()
        val cases = listOf(
            // (narrow, dark, subtitle)
            Triple(true, true, "LXNER, quiizzzmeow"),
            Triple(true, false, "LXNER, quiizzzmeow"),
            Triple(false, true, "LXNER, quiizzzmeow, кто-то ещё"),
        )
        for ((narrow, dark, subtitle) in cases) {
            val width = if (narrow) 296 else 360
            val circleSize = if (narrow) 232 else 284
            val height = circleSize + 68
            val radius = circleSize / 2.0
            val cx = width / 2.0
            val cy = circleSize / 2.0
            val barTopY = height - 84
            val card = LCard(
                title = "Новый сингл",
                subtitle = subtitle,
                sub2 = "сингл • 8 декабря",
                bg = RgbColor(110, 92, 74),
                target = "album:999",
            )
            val scene = ImageComposeScene(width = width, height = height, density = Density(1f)) {
                YaWaveTheme(dark = dark) {
                    CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                        NewReleaseCard(card = card, narrow = narrow, onClick = {}, onPlay = {})
                    }
                }
            }
            try {
                val bmp = org.jetbrains.skia.Bitmap.makeFromImage(scene.render())
                var leftOutsideWhite = 0
                var rightOutsideWhite = 0
                for (y in (barTopY - 34) until (barTopY - 6)) {
                    val dy = y - cy
                    if (dy * dy >= radius * radius) continue
                    val halfChord = kotlin.math.sqrt(radius * radius - dy * dy)
                    val leftEdge = (cx - halfChord - 2.0).toInt()
                    val rightEdge = (cx + halfChord + 2.0).toInt()
                    for (x in 12..leftEdge) {
                        val argb = bmp.getColor(x, y)
                        val a = (argb ushr 24) and 0xFF
                        val r = (argb shr 16) and 0xFF
                        val g = (argb shr 8) and 0xFF
                        val b = argb and 0xFF
                        if (a > 200 && r > 200 && g > 200 && b > 200) leftOutsideWhite++
                    }
                    for (x in rightEdge until (width - 12)) {
                        val argb = bmp.getColor(x, y)
                        val a = (argb ushr 24) and 0xFF
                        val r = (argb shr 16) and 0xFF
                        val g = (argb shr 8) and 0xFF
                        val b = argb and 0xFF
                        if (a > 200 && r > 200 && g > 200 && b > 200) rightOutsideWhite++
                    }
                }
                assertTrue(
                    leftOutsideWhite > 0 && rightOutsideWhite > 0,
                    "Expected artist name '$subtitle' (narrow=$narrow, dark=$dark) to render unclipped outside CircleShape, got left=$leftOutsideWhite right=$rightOutsideWhite",
                )
            } finally {
                scene.close()
            }
        }
    }
}
