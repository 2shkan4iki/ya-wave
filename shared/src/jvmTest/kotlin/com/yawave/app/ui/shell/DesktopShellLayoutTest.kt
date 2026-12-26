package com.yawave.app.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.Pin
import com.yawave.app.network.model.Track
import com.yawave.app.ui.assets.LocalSpriteSheet
import com.yawave.app.ui.assets.PlatformAssetStorage
import com.yawave.app.ui.assets.SpriteSheet
import com.yawave.app.ui.components.CardTile
import com.yawave.app.ui.components.PlaylistCardMenuItems
import com.yawave.app.ui.components.TrackRow
import com.yawave.app.ui.i18n.RuStrings
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.theme.YaWaveTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class DesktopShellLayoutTest {

    private fun loadRealSprite(): SpriteSheet? =
        PlatformAssetStorage.readFromLocalBundle("app/icons/sprite.svg")
            ?.decodeToString()
            ?.let(::SpriteSheet)

    private fun semanticsNodes(scene: ImageComposeScene): List<SemanticsNode> {
        fun descendants(node: SemanticsNode): Sequence<SemanticsNode> = sequence {
            yield(node)
            node.children.forEach { yieldAll(descendants(it)) }
        }
        return scene.semanticsOwners.asSequence()
            .flatMap { descendants(it.unmergedRootSemanticsNode) }
            .toList()
    }

    private fun samplePlayer(formatLabel: String = "FLAC"): PlayerUiState = PlayerUiState(
        queue = listOf(
            Track(
                id = "123",
                title = "Очень длинное название трека для проверки обрезки",
                artists = "SLAVA MARLOW",
                artistList = listOf(Named(id = "a1", name = "SLAVA MARLOW")),
                explicit = true,
                durationMs = 180_000L,
            ),
        ),
        index = 0,
        isPlaying = true,
        positionSec = 60f,
        formatLabel = formatLabel,
    )

    @Test
    fun desktopNavbarSpansFullHeightAndPlayerBarSitsUnderContentAt960x1080() {
        val sprite = loadRealSprite()
        var navbarBounds: Rect? = null
        var contentBounds: Rect? = null
        var playerBarBounds: Rect? = null

        val scene = ImageComposeScene(width = 960, height = 1080, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        DesktopNavbar(
                            currentRoute = AppRoute.Collection,
                            collapsed = false,
                            pins = emptyList(),
                            accountName = "Дмитрий Тарханов",
                            accountLogin = "dmitry",
                            avatarUrl = null,
                            hasPlus = true,
                            darkTheme = true,
                            onSelectRoute = {},
                            onToggleCollapse = {},
                            onOpenPin = {},
                            onOpenHistory = {},
                            onToggleTheme = {},
                            onOpenSettings = {},
                            onOpenShortcuts = {},
                            onLogout = {},
                            modifier = Modifier.onGloballyPositioned { navbarBounds = it.boundsInRoot() },
                        )
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .padding(top = 8.dp, start = 8.dp, end = 12.dp)
                                    .onGloballyPositioned { contentBounds = it.boundsInRoot() },
                            )
                            Spacer(Modifier.height(12.dp))
                            DesktopPlayerBar(
                                player = samplePlayer(formatLabel = "FLAC"),
                                audioQuality = 320,
                                isLiked = true,
                                isDisliked = false,
                                onTogglePlay = {},
                                onPrev = {},
                                onNext = {},
                                onSeek = {},
                                onToggleLike = {},
                                onToggleDislike = {},
                                onToggleShuffle = {},
                                onCycleRepeat = {},
                                onVolumeChange = {},
                                onToggleMute = {},
                                onOpenQueue = {},
                                onOpenLyrics = {},
                                onSelectQuality = {},
                                onOpenFullscreen = {},
                                onOpenTrackMenu = {},
                                onArtistClick = {},
                                modifier = Modifier
                                    .padding(start = 8.dp, end = 12.dp, bottom = 12.dp)
                                    .onGloballyPositioned { playerBarBounds = it.boundsInRoot() },
                            )
                        }
                    }
                }
            }
        }
        try {
            scene.render()
            val nav = assertNotNull(navbarBounds)
            val content = assertNotNull(contentBounds)
            val player = assertNotNull(playerBarBounds)

            // 1. Sidebar spans full window height and is never covered by player bar
            assertEquals(0f, nav.top, 0.5f)
            assertEquals(1080f, nav.bottom, 0.5f)
            assertEquals(204f, nav.width, 0.5f)
            assertTrue(nav.right <= player.left, "Navbar ($nav) must not overlap PlayerBar ($player)")

            // 2. PlayerBar aligns horizontally with ContentFrame and sits 12dp below it
            assertEquals(content.left, player.left, 0.5f)
            assertEquals(content.right, player.right, 0.5f)
            assertEquals(80f, player.height, 0.5f)
            assertEquals(12f, player.top - content.bottom, 0.5f)
            assertEquals(1080f - 12f, player.bottom, 0.5f)

            val hasFormatBadge = semanticsNodes(scene).any { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text.contains("FLAC") } == true
            }
            assertFalse(hasFormatBadge, "Audio quality badge (FLAC) must not be displayed in DesktopPlayerBar")
        } finally {
            scene.close()
        }
    }

    @Test
    fun desktopShellRendersCleanlyAtNarrowDesktop680x600AndCollapsedLightTheme() {
        val sprite = loadRealSprite()

        // Narrow desktop (680x600, expanded sidebar -> 456dp tight player bar)
        var narrowBarBounds: Rect? = null
        val narrowScene = ImageComposeScene(width = 680, height = 600, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        DesktopNavbar(
                            currentRoute = AppRoute.Wave,
                            collapsed = false,
                            pins = emptyList(),
                            accountName = "User",
                            accountLogin = "user",
                            avatarUrl = null,
                            hasPlus = true,
                            darkTheme = true,
                            onSelectRoute = {},
                            onToggleCollapse = {},
                            onOpenPin = {},
                            onOpenHistory = {},
                            onToggleTheme = {},
                            onOpenSettings = {},
                            onOpenShortcuts = {},
                            onLogout = {},
                        )
                        Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                            Spacer(Modifier.weight(1f))
                            DesktopPlayerBar(
                                player = samplePlayer(formatLabel = "FLAC"),
                                audioQuality = 320,
                                isLiked = false,
                                isDisliked = false,
                                onTogglePlay = {},
                                onPrev = {},
                                onNext = {},
                                onSeek = {},
                                onToggleLike = {},
                                onToggleDislike = {},
                                onToggleShuffle = {},
                                onCycleRepeat = {},
                                onVolumeChange = {},
                                onToggleMute = {},
                                onOpenQueue = {},
                                onOpenLyrics = {},
                                onSelectQuality = {},
                                onOpenFullscreen = {},
                                onOpenTrackMenu = {},
                                onArtistClick = {},
                                modifier = Modifier
                                    .padding(start = 8.dp, end = 12.dp, bottom = 12.dp)
                                    .onGloballyPositioned { narrowBarBounds = it.boundsInRoot() },
                            )
                        }
                    }
                }
            }
        }
        try {
            val img = narrowScene.render()
            assertEquals(680, img.width)
            assertEquals(600, img.height)

            val bar = assertNotNull(narrowBarBounds)
            val nodes = semanticsNodes(narrowScene)
            val expectedDescriptions = listOf(
                RuStrings.dislike,
                RuStrings.shuffle,
                RuStrings.previous,
                RuStrings.pause,
                RuStrings.next,
                RuStrings.repeat,
                RuStrings.like,
                RuStrings.lyrics,
                RuStrings.queue,
                RuStrings.soundSettings,
                RuStrings.volume,
            )
            for (desc in expectedDescriptions) {
                val node = assertNotNull(
                    nodes.firstOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf(desc) },
                    "Button '$desc' must remain rendered at 680x600",
                )
                val b = node.boundsInRoot
                assertTrue(b.width > 0f && b.height > 0f, "Button '$desc' must have positive size, got $b")
                assertTrue(
                    b.left >= bar.left - 0.5f && b.right <= bar.right + 0.5f &&
                        b.top >= bar.top - 0.5f && b.bottom <= bar.bottom + 0.5f,
                    "Button '$desc' ($b) must fit within PlayerBar bounds ($bar)",
                )
            }
            val hasFormatBadge = nodes.any { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text.contains("FLAC") } == true
            }
            assertFalse(hasFormatBadge, "Audio quality badge (FLAC) must not be displayed at 680x600")
        } finally {
            narrowScene.close()
        }

        // Collapsed sidebar (72dp) + Light theme + no track playing
        var collapsedNavBounds: Rect? = null
        val lightCollapsedScene = ImageComposeScene(width = 960, height = 720, density = Density(1f)) {
            YaWaveTheme(dark = false) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        DesktopNavbar(
                            currentRoute = AppRoute.Collection,
                            collapsed = true,
                            pins = emptyList(),
                            accountName = "User",
                            accountLogin = "user",
                            avatarUrl = null,
                            hasPlus = false,
                            darkTheme = false,
                            onSelectRoute = {},
                            onToggleCollapse = {},
                            onOpenPin = {},
                            onOpenHistory = {},
                            onToggleTheme = {},
                            onOpenSettings = {},
                            onOpenShortcuts = {},
                            onLogout = {},
                            modifier = Modifier.onGloballyPositioned { collapsedNavBounds = it.boundsInRoot() },
                        )
                        Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                            Spacer(Modifier.weight(1f))
                            DesktopPlayerBar(
                                player = PlayerUiState(),
                                audioQuality = 192,
                                isLiked = false,
                                isDisliked = false,
                                onTogglePlay = {},
                                onPrev = {},
                                onNext = {},
                                onSeek = {},
                                onToggleLike = {},
                                onToggleDislike = {},
                                onToggleShuffle = {},
                                onCycleRepeat = {},
                                onVolumeChange = {},
                                onToggleMute = {},
                                onOpenQueue = {},
                                onOpenLyrics = {},
                                onSelectQuality = {},
                                onOpenFullscreen = {},
                                onOpenTrackMenu = {},
                                onArtistClick = {},
                                modifier = Modifier.padding(start = 8.dp, end = 12.dp, bottom = 12.dp),
                            )
                        }
                    }
                }
            }
        }
        try {
            lightCollapsedScene.render()
            val nav = assertNotNull(collapsedNavBounds)
            assertEquals(72f, nav.width, 0.5f)
            assertEquals(720f, nav.height, 0.5f)
        } finally {
            lightCollapsedScene.close()
        }
    }

    @Test
    fun playerBarSeekTooltipAndSidebarPinsAndPlaylistCardRenderCleanlyOnHover() {
        val sprite = loadRealSprite()
        val pins = listOf(
            Pin(title = "Любимое", subtitle = "Моя волна", cover = null, round = false, target = "station:user:onyourwave"),
            Pin(title = "С другом", subtitle = "Моя волна на двоих", cover = null, round = true, target = "station:multivibe:42"),
            Pin(title = "Просто кайф", subtitle = "Плейлист", cover = null, round = false, target = "playlist:1:100"),
        )
        var unpinned: Pin? = null

        val scene = ImageComposeScene(width = 960, height = 640, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        DesktopNavbar(
                            currentRoute = AppRoute.Collection,
                            collapsed = false,
                            pins = pins,
                            accountName = "User",
                            accountLogin = "user",
                            avatarUrl = null,
                            hasPlus = true,
                            darkTheme = true,
                            onSelectRoute = {},
                            onToggleCollapse = {},
                            onOpenPin = {},
                            onUnpinPin = { unpinned = it },
                            onOpenHistory = {},
                            onToggleTheme = {},
                            onOpenSettings = {},
                            onOpenShortcuts = {},
                            onLogout = {},
                        )
                        Column(modifier = Modifier.weight(1f).fillMaxHeight().padding(16.dp)) {
                            TrackRow(
                                track = samplePlayer().currentTrack!!.copy(best = true),
                                showBestMark = true,
                                onPlay = {},
                                onLike = {},
                                onMore = {},
                            )
                            Spacer(Modifier.height(16.dp))
                            CardTile(
                                title = "Просто кайф",
                                subtitle = "12 треков",
                                onClick = {},
                                onPlay = {},
                                onWave = {},
                                onPin = {},
                                moreMenuContent = { dismiss ->
                                    PlaylistCardMenuItems(
                                        target = "playlist:1:100",
                                        isPinned = false,
                                        onPlay = {},
                                        onWave = {},
                                        onTogglePin = {},
                                        onOpen = {},
                                        onDismiss = dismiss,
                                    )
                                },
                            )
                            Spacer(Modifier.weight(1f))
                            DesktopPlayerBar(
                                player = samplePlayer(formatLabel = "FLAC"),
                                audioQuality = 320,
                                isLiked = true,
                                isDisliked = false,
                                onTogglePlay = {},
                                onPrev = {},
                                onNext = {},
                                onSeek = {},
                                onToggleLike = {},
                                onToggleDislike = {},
                                onToggleShuffle = {},
                                onCycleRepeat = {},
                                onVolumeChange = {},
                                onToggleMute = {},
                                onOpenQueue = {},
                                onOpenLyrics = {},
                                onOpenFullscreen = {},
                                onOpenTrackMenu = {},
                                onArtistClick = {},
                            )
                        }
                    }
                }
            }
        }
        try {
            scene.render()
            // Hover over progress bar near top of DesktopPlayerBar (y ~ 640 - 16 - 80 + 2 = 546)
            scene.sendPointerEvent(PointerEventType.Move, Offset(450f, 546f))
            scene.render()
            // Hover over TrackRow to trigger smooth duration -> 3-dots crossfade
            scene.sendPointerEvent(PointerEventType.Move, Offset(320f, 40f))
            scene.render(nanoTime = 200_000_000L)
            // Hover over playlist CardTile to trigger 4-button overlay
            scene.sendPointerEvent(PointerEventType.Move, Offset(300f, 160f))
            scene.render()
            assertEquals(null, unpinned)
        } finally {
            scene.close()
        }
    }

    @Test
    fun seekBarHoverRendersVisibleTooltipTextPixelsAbovePlayerBar() {
        val sprite = loadRealSprite()
        var barBounds: Rect? = null
        val scene = ImageComposeScene(width = 800, height = 240, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xFF141414)),
                    ) {
                        Spacer(Modifier.weight(1f))
                        DesktopPlayerBar(
                            player = samplePlayer(formatLabel = "FLAC"),
                            audioQuality = 320,
                            isLiked = true,
                            isDisliked = false,
                            onTogglePlay = {},
                            onPrev = {},
                            onNext = {},
                            onSeek = {},
                            onToggleLike = {},
                            onToggleDislike = {},
                            onToggleShuffle = {},
                            onCycleRepeat = {},
                            onVolumeChange = {},
                            onToggleMute = {},
                            onOpenQueue = {},
                            onOpenLyrics = {},
                            onOpenFullscreen = {},
                            onOpenTrackMenu = {},
                            onArtistClick = {},
                            modifier = Modifier
                                .padding(horizontal = 12.dp, vertical = 12.dp)
                                .onGloballyPositioned { barBounds = it.boundsInRoot() },
                        )
                    }
                }
            }
        }
        try {
            val beforeImg = scene.render()
            val bar = assertNotNull(barBounds)

            fun countBrightPixelsAboveBar(img: org.jetbrains.skia.Image): Int {
                val bmp = org.jetbrains.skia.Bitmap.makeFromImage(img)
                var count = 0
                val yStart = (bar.top.toInt() - 40).coerceAtLeast(0)
                val yEnd = (bar.top.toInt() - 6).coerceAtLeast(yStart)
                val xStart = (bar.left.toInt() + 200).coerceAtLeast(0)
                val xEnd = (bar.left.toInt() + 600).coerceAtMost(bmp.width - 1)
                for (y in yStart until yEnd) {
                    for (x in xStart until xEnd) {
                        val argb = bmp.getColor(x, y)
                        val r = (argb ushr 16) and 0xFF
                        val g = (argb ushr 8) and 0xFF
                        val b = argb and 0xFF
                        if (r > 180 && g > 180 && b > 180) count++
                    }
                }
                return count
            }

            assertEquals(0, countBrightPixelsAboveBar(beforeImg), "No tooltip text pixels should exist before hovering seek bar")

            // Hover over progress bar near center (x = 400, y = bar.top + 1)
            scene.sendPointerEvent(PointerEventType.Move, Offset(400f, bar.top + 1f))
            scene.render()
            val afterImg = scene.render()
            val brightPixels = countBrightPixelsAboveBar(afterImg)
            assertTrue(
                brightPixels > 25,
                "Expected visible white time tooltip text pixels above PlayerBar on seek hover, found only $brightPixels",
            )
        } finally {
            scene.close()
        }
    }

    @Test
    fun albumCardTileHoverTriggersPlayPinAndLikeOverlayActions() {
        val sprite = loadRealSprite()
        var played = false
        var pinned = false
        var liked = false
        val scene = ImageComposeScene(width = 240, height = 260, density = Density(1f)) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(LocalSpriteSheet provides sprite) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xFF141414))
                            .padding(16.dp),
                    ) {
                        CardTile(
                            title = "Test Album",
                            subtitle = "Test Artist",
                            isPinned = false,
                            isLiked = false,
                            cardWidth = 186.dp,
                            onClick = {},
                            onPlay = { played = true },
                            onPin = { pinned = true },
                            onLike = { liked = true },
                        )
                    }
                }
            }
        }
        try {
            scene.render(nanoTime = 0L)
            // Hover over the album card and advance frames so the 160ms overlay fade-in completes
            scene.sendPointerEvent(PointerEventType.Move, Offset(100f, 100f))
            scene.render(nanoTime = 16_000_000L)
            scene.render(nanoTime = 32_000_000L)
            scene.render(nanoTime = 250_000_000L)
            scene.render(nanoTime = 270_000_000L)

            // Pin button is aligned TopEnd inside 186x186 box (offset 16,16) with 10dp padding -> center ~(174, 44)
            scene.sendPointerEvent(PointerEventType.Move, Offset(174f, 44f))
            scene.sendPointerEvent(PointerEventType.Press, Offset(174f, 44f))
            scene.sendPointerEvent(PointerEventType.Release, Offset(174f, 44f))
            scene.render(nanoTime = 290_000_000L)

            // Play button is aligned BottomStart (48dp) -> center ~(50, 168)
            scene.sendPointerEvent(PointerEventType.Move, Offset(50f, 168f))
            scene.sendPointerEvent(PointerEventType.Press, Offset(50f, 168f))
            scene.sendPointerEvent(PointerEventType.Release, Offset(50f, 168f))
            scene.render(nanoTime = 310_000_000L)

            // Like button is aligned BottomEnd (36dp) -> center ~(174, 174)
            scene.sendPointerEvent(PointerEventType.Move, Offset(174f, 174f))
            scene.sendPointerEvent(PointerEventType.Press, Offset(174f, 174f))
            scene.sendPointerEvent(PointerEventType.Release, Offset(174f, 174f))
            scene.render(nanoTime = 330_000_000L)

            assertTrue(pinned, "Expected Pin overlay button click to invoke onPin")
            assertTrue(played, "Expected Play overlay button click to invoke onPlay")
            assertTrue(liked, "Expected Like overlay button click to invoke onLike")
        } finally {
            scene.close()
        }
    }
}
