package com.yawave.app.sync.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.Track
import com.yawave.app.sync.protocol.GuestActionKind
import com.yawave.app.sync.protocol.GuestRequestedTrack
import com.yawave.app.sync.protocol.OfflineRoomTransportMode
import com.yawave.app.ui.assets.LocalSpriteSheet
import com.yawave.app.ui.assets.PlatformAssetStorage
import com.yawave.app.ui.assets.SpriteSheet
import com.yawave.app.ui.components.LocalTrackMenuCallbacks
import com.yawave.app.ui.components.TrackMenuCallbacks
import com.yawave.app.ui.i18n.EnStrings
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.i18n.RuStrings
import com.yawave.app.ui.screens.MobileTrackShareModalSheet
import com.yawave.app.ui.screens.ModalOverlay
import com.yawave.app.ui.shell.LocalIsMobileLayout
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.formatGuestActionDescription
import com.yawave.app.ui.theme.YaWaveTheme
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

@OptIn(ExperimentalComposeUiApi::class)
class GuestActionApprovalDialogRenderTest {

    private fun loadRealSprite(): SpriteSheet? =
        PlatformAssetStorage.readFromLocalBundle("app/icons/sprite.svg")
            ?.decodeToString()
            ?.let(::SpriteSheet)

    private fun dummyApi(): YaMusicApi = YaMusicApi(
        HttpClient(MockEngine {
            respond(
                content = """{"result":{}}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }),
    )

    @Test
    fun guestActionApprovalDialogRendersDetailsQueueBadgeAndInvokesApproveDenyCallbacks() {
        val sprite = loadRealSprite()
        val approvedIds = mutableListOf<String>()
        val deniedIds = mutableListOf<String>()
        val request = PendingGuestActionRequestUi(
            requestId = "req-42",
            senderPeerId = "peer-1",
            requesterName = "Алиса",
            action = GuestActionKind.PLAY_NEXT,
            targetTrack = GuestRequestedTrack(
                trackId = "track-7",
                title = "Midnight Drive",
                artists = "Neon Pulse",
                durationMs = 195_000L,
            ),
            receivedAtMs = 1_000L,
        )

        for (dark in listOf(true, false)) {
            val scene = SceneDriver(width = 420, height = 840) {
                YaWaveTheme(dark = dark) {
                    CompositionLocalProvider(
                        LocalSpriteSheet provides sprite,
                        LocalStrings provides RuStrings,
                    ) {
                        GuestActionApprovalDialog(
                            request = request,
                            pendingCount = 3,
                            onApprove = approvedIds::add,
                            onDeny = deniedIds::add,
                        )
                    }
                }
            }
            scene.use { driver ->
                driver.settle()
                driver.assertHasText(RuStrings.hostApprovalTitle)
                driver.assertHasText("Алиса")
                driver.assertHasText(
                    formatGuestActionDescription(
                        strings = RuStrings,
                        action = GuestActionKind.PLAY_NEXT,
                        targetTrackTitle = "Midnight Drive",
                    ),
                )
                driver.assertHasText("Midnight Drive")
                driver.assertHasText("Neon Pulse")
                driver.assertHasText("${RuStrings.hostApprovalQueueCounter}: 1 / 3")
                assertEquals("Да", RuStrings.hostApprovalYes)
                assertEquals("Нет", RuStrings.hostApprovalNo)
                driver.assertHasText("Да")
                driver.assertHasText("Нет")

                driver.clickText("Да")
                driver.clickText("Нет")
                driver.click(Offset(8f, 8f))
            }
        }

        assertEquals(listOf("req-42", "req-42"), approvedIds)
        assertEquals(listOf("req-42", "req-42", "req-42", "req-42"), deniedIds)
    }

    @Test
    fun guestActionApprovalDialogHidesQueueBadgeAndTrackBoxWhenSingleSeekRequest() {
        val sprite = loadRealSprite()
        val request = PendingGuestActionRequestUi(
            requestId = "req-seek",
            senderPeerId = "peer-2",
            requesterName = "Bob",
            action = GuestActionKind.SEEK,
            targetPositionMs = 83_000L,
            targetTrack = null,
            receivedAtMs = 2_000L,
        )

        val scene = SceneDriver(width = 420, height = 800) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(
                    LocalSpriteSheet provides sprite,
                    LocalStrings provides EnStrings,
                ) {
                    GuestActionApprovalDialog(
                        request = request,
                        pendingCount = 1,
                        onApprove = {},
                        onDeny = {},
                    )
                }
            }
        }
        scene.use { driver ->
            driver.settle()
            driver.assertHasText(EnStrings.hostApprovalTitle)
            assertEquals("Yes", EnStrings.hostApprovalYes)
            assertEquals("No", EnStrings.hostApprovalNo)
            driver.assertHasText("Yes")
            driver.assertHasText("No")
            driver.assertHasText("Bob")
            driver.assertHasText(
                formatGuestActionDescription(
                    strings = EnStrings,
                    action = GuestActionKind.SEEK,
                    targetPositionMs = 83_000L,
                ),
            )
            assertNull(driver.findTextOrNull("${EnStrings.hostApprovalQueueCounter}: 1 / 1"))
        }
    }

    @Test
    fun guestActionApprovalDialogCentersApproveAndDenyButtonText() {
        val sprite = loadRealSprite()
        val request = PendingGuestActionRequestUi(
            requestId = "req-center",
            senderPeerId = "peer-3",
            requesterName = "Алиса",
            action = GuestActionKind.PLAY_NEXT,
            targetTrack = GuestRequestedTrack(
                trackId = "track-8",
                title = "Midnight Drive",
                artists = "Neon Pulse",
                durationMs = 195_000L,
            ),
            receivedAtMs = 3_000L,
        )

        val scene = SceneDriver(width = 420, height = 840) {
            YaWaveTheme(dark = true) {
                CompositionLocalProvider(
                    LocalSpriteSheet provides sprite,
                    LocalStrings provides RuStrings,
                ) {
                    GuestActionApprovalDialog(
                        request = request,
                        pendingCount = 1,
                        onApprove = {},
                        onDeny = {},
                    )
                }
            }
        }
        scene.use { driver ->
            driver.settle()

            val noText = assertNotNull(driver.findTextOrNull("Нет"), "Expected 'Нет' text node")
            val yesText = assertNotNull(driver.findTextOrNull("Да"), "Expected 'Да' text node")
            val noButton = driver.findClickableContainerForText("Нет")
            val yesButton = driver.findClickableContainerForText("Да")

            val noTextBounds = noText.boundsInWindow
            val yesTextBounds = yesText.boundsInWindow
            val noButtonBounds = noButton.boundsInWindow
            val yesButtonBounds = yesButton.boundsInWindow

            assertTrue(
                noButtonBounds.right < yesButtonBounds.left,
                "Expected 'Нет' button ($noButtonBounds) to be left of 'Да' button ($yesButtonBounds)",
            )
            assertTrue(
                abs(noButtonBounds.width - yesButtonBounds.width) <= 2f,
                "Expected equal button widths, got left=${noButtonBounds.width}, right=${yesButtonBounds.width}",
            )
            assertTrue(
                abs(noTextBounds.center.x - noButtonBounds.center.x) <= 2f,
                "Expected 'Нет' text center x (${noTextBounds.center.x}) to match button center x (${noButtonBounds.center.x})",
            )
            assertTrue(
                abs(yesTextBounds.center.x - yesButtonBounds.center.x) <= 2f,
                "Expected 'Да' text center x (${yesTextBounds.center.x}) to match button center x (${yesButtonBounds.center.x})",
            )
            assertTrue(
                abs(noTextBounds.center.y - noButtonBounds.center.y) <= 2f &&
                    abs(yesTextBounds.center.y - yesButtonBounds.center.y) <= 2f,
                "Expected button labels to be vertically centered",
            )
            assertTrue(
                noTextBounds.left - noButtonBounds.left > 20f &&
                    noButtonBounds.right - noTextBounds.right > 20f,
                "Expected 'Нет' text ($noTextBounds) to be centered with symmetric margins inside button ($noButtonBounds)",
            )
            assertTrue(
                yesTextBounds.left - yesButtonBounds.left > 20f &&
                    yesButtonBounds.right - yesTextBounds.right > 20f,
                "Expected 'Да' text ($yesTextBounds) to be centered with symmetric margins inside button ($yesButtonBounds)",
            )
        }
    }

    @Test
    fun modalOverlayRendersTrackShareMenuWithOfflineRoomAndLinkOptions() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)
        val track = Track(
            id = "track-99",
            title = "Skyline",
            artists = "Aurora Band",
            artistList = listOf(Named("art-1", "Aurora Band")),
            durationMs = 210_000L,
        )

        try {
            store.setOfflineRoomEnabled(true)
            store.setOfflineRoomTransportMode(OfflineRoomTransportMode.WIFI)
            store.openModal(ActiveModal.TrackShareMenu(track))

            val wifiScene = SceneDriver(width = 420, height = 840) {
                val state by store.state.collectAsState()
                YaWaveTheme(dark = true) {
                    CompositionLocalProvider(
                        LocalSpriteSheet provides sprite,
                        LocalStrings provides RuStrings,
                        LocalIsMobileLayout provides true,
                    ) {
                        val modal = state.activeModal
                        if (modal != null) {
                            ModalOverlay(
                                modal = modal,
                                state = state,
                                store = store,
                                onLogout = {},
                            )
                        }
                    }
                }
            }
            wifiScene.use { driver ->
                driver.settle()
                driver.assertHasText("Skyline")
                driver.assertHasText("Aurora Band")
                driver.assertHasText(RuStrings.shareOfflineRoomTitle)
                driver.assertHasText(RuStrings.shareOfflineRoomSubtitleWifi)
                driver.assertHasText(RuStrings.shareLinkOptionTitle)
                driver.assertHasText(RuStrings.shareLinkOptionSubtitle)

                driver.clickText(RuStrings.shareOfflineRoomTitle)
                driver.settle()
            }

            assertNull(store.state.value.activeModal)
            assertEquals(AppRoute.SyncRoom, store.state.value.route)
            assertEquals(listOf("track-99"), store.state.value.player.queue.map { it.id })

            // Verify BLE subtitle on mobile platform & share-link option flow
            store.openModal(ActiveModal.TrackShareMenu(track))

            val bleScene = SceneDriver(width = 420, height = 840) {
                val state by store.state.collectAsState()
                YaWaveTheme(dark = false) {
                    CompositionLocalProvider(
                        LocalSpriteSheet provides sprite,
                        LocalStrings provides RuStrings,
                        LocalIsMobileLayout provides true,
                    ) {
                        val modal = state.activeModal
                        if (modal is ActiveModal.TrackShareMenu) {
                            MobileTrackShareModalSheet(
                                track = modal.track,
                                expanded = true,
                                state = state.copy(offlineRoomTransportMode = OfflineRoomTransportMode.BLE),
                                store = store,
                                isMobilePlatform = true,
                            )
                        }
                    }
                }
            }
            bleScene.use { driver ->
                driver.settle()
                driver.assertHasText(RuStrings.shareOfflineRoomSubtitleBle)
                driver.clickText(RuStrings.shareLinkOptionTitle)
                driver.settle()
            }

            assertNull(store.state.value.activeModal)
            assertEquals(RuStrings.linkCopied, store.state.value.toast)
        } finally {
            store.release()
            scope.cancel()
            api.close()
        }
    }

    @Test
    fun mobileTrackMenuShareButtonOpensTrackShareMenuWithoutDismissRace() {
        val sprite = loadRealSprite()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)
        val track = Track(
            id = "track-55",
            title = "Echoes",
            artists = "Solaris",
            artistList = listOf(Named("art-2", "Solaris")),
            durationMs = 180_000L,
        )

        try {
            store.setOfflineRoomEnabled(true)
            store.openModal(ActiveModal.TrackMenu(track))
            val callbacks = TrackMenuCallbacks(
                likedTrackIds = emptySet(),
                onToggleLike = {},
                onPlayNext = {},
                onAppendToQueue = {},
                onShareTrack = { t -> store.openModal(ActiveModal.TrackShareMenu(t)) },
                onOpenAlbum = { _, _ -> },
                onOpenArtist = {},
                onOpenTrackAbout = {},
            )

            val scene = SceneDriver(width = 420, height = 840) {
                val state by store.state.collectAsState()
                YaWaveTheme(dark = true) {
                    CompositionLocalProvider(
                        LocalSpriteSheet provides sprite,
                        LocalStrings provides RuStrings,
                        LocalIsMobileLayout provides true,
                        LocalTrackMenuCallbacks provides callbacks,
                    ) {
                        val modal = state.activeModal
                        if (modal != null) {
                            ModalOverlay(
                                modal = modal,
                                state = state,
                                store = store,
                                onLogout = {},
                            )
                        }
                    }
                }
            }
            scene.use { driver ->
                driver.settle()
                driver.clickContentDescription(RuStrings.share)
                driver.settle()
                assertEquals(ActiveModal.TrackShareMenu(track), store.state.value.activeModal)
                driver.assertHasText(RuStrings.shareOfflineRoomTitle)
                driver.assertHasText(RuStrings.shareLinkOptionTitle)
            }
        } finally {
            store.release()
            scope.cancel()
            api.close()
        }
    }

    private class SceneDriver(
        width: Int,
        height: Int,
        content: @androidx.compose.runtime.Composable () -> Unit,
    ) : AutoCloseable {
        private var nowNanos = 0L
        private val scene = ImageComposeScene(width = width, height = height, density = Density(1f), content = content)

        init {
            frame()
            frame()
        }

        fun settle() {
            repeat(40) { frame() }
        }

        fun assertHasText(text: String) {
            assertNotNull(findTextOrNull(text), "Expected text '$text' to be rendered")
        }

        fun findTextOrNull(text: String): SemanticsNode? = allSemanticsNodes().firstOrNull { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text } == text
        }

        fun findClickableContainerForText(text: String): SemanticsNode {
            val textNode = assertNotNull(findTextOrNull(text), "Text '$text' not found")
            var current = textNode.parent
            while (current != null) {
                if (current.config.getOrNull(SemanticsActions.OnClick) != null) {
                    return current
                }
                current = current.parent
            }
            error("Clickable container for text '$text' not found")
        }

        fun clickText(text: String) {
            val node = assertNotNull(findTextOrNull(text), "Clickable text '$text' not found")
            click(node.boundsInWindow.center)
        }

        fun clickContentDescription(description: String) {
            val node = assertNotNull(
                allSemanticsNodes().firstOrNull { node ->
                    node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(description) == true
                },
                "Node with contentDescription '$description' not found",
            )
            click(node.boundsInWindow.center)
        }

        fun click(position: Offset) {
            val pressMillis = nowNanos / 1_000_000L + 10L
            scene.sendPointerEvent(PointerEventType.Press, position, timeMillis = pressMillis)
            scene.sendPointerEvent(PointerEventType.Release, position, timeMillis = pressMillis + 10L)
            frame()
            frame()
        }

        private fun allSemanticsNodes(): Sequence<SemanticsNode> =
            scene.semanticsOwners.asSequence().flatMap { descendants(it.unmergedRootSemanticsNode) }

        private fun descendants(node: SemanticsNode): Sequence<SemanticsNode> = sequence {
            yield(node)
            node.children.forEach { yieldAll(descendants(it)) }
        }

        private fun frame() {
            nowNanos += 16_000_000L
            val img = scene.render(nowNanos)
            assertTrue(img.width > 0 && img.height > 0)
            img.close()
        }

        override fun close() = scene.close()
    }
}
