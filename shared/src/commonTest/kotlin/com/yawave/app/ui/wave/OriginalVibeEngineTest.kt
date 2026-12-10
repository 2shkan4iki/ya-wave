package com.yawave.app.ui.wave

import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.likesCover
import com.yawave.app.network.model.Pin
import com.yawave.app.network.model.RgbColor
import com.yawave.app.network.model.UserCollection
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.CollectionUiState
import com.yawave.app.ui.state.WaveAnimationStyle
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OriginalVibeEngineTest {

    @Test
    fun originalVibeRendererProducesValidPremultipliedRgbaFramesThatAnimate() {
        val renderer = OriginalVibeRenderer(res = 64, grid = 4)
        val state = VibeWorkerState(initialTime = 10.0)
        val uniforms = VibeUniforms()

        state.setPalette(VibePalette.DEFAULT)
        state.setPlaying(true)
        state.step(40.0, uniforms)

        val painted1 = renderer.renderFrame(uniforms)
        assertTrue(painted1 > 200, "Expected visible vibe pixels, got $painted1")

        // Verify premultiplied alpha invariant (r,g,b <= a) for every pixel
        val snap1 = renderer.rgbaBuffer.copyOf()
        for (i in 0 until renderer.res * renderer.res) {
            val p = i * 4
            val r = snap1[p].toInt() and 0xFF
            val g = snap1[p + 1].toInt() and 0xFF
            val b = snap1[p + 2].toInt() and 0xFF
            val a = snap1[p + 3].toInt() and 0xFF
            assertTrue(r <= a + 1 && g <= a + 1 && b <= a + 1, "Premul violation at pixel $i: rgba=($r,$g,$b,$a)")
        }

        // Advance time and switch palette -> pixels must evolve
        state.setPalette(VibePalette.fromRgb(RgbColor(30, 180, 255)))
        repeat(15) { state.step(40.0, uniforms) }
        val painted2 = renderer.renderFrame(uniforms)
        assertTrue(painted2 > 200, "Expected visible vibe pixels on frame 2, got $painted2")
        assertNotEquals(snap1.contentHashCode(), renderer.rgbaBuffer.contentHashCode(), "Animation frame should evolve over time")
    }

    @Test
    fun resolvedLikesCoverPrefersPinCoverThenLikesCoverThenCollectionCover() {
        val pinCover = "avatars.yandex.net/get-music-misc/28592/pin-3d-heart/%%"
        val apiCover = "avatars.yandex.net/get-music-misc/28592/api-3d-heart/%%"
        val colCover = "avatars.yandex.net/get-music-misc/28592/col-3d-heart/%%"

        val withPin = AppUiState(
            pins = listOf(Pin(title = "Мне нравится", subtitle = "Плейлист", cover = pinCover, target = "playlist:42:3")),
            likesCover = apiCover,
            collection = CollectionUiState(data = UserCollection(likesCover = colCover)),
        )
        assertEquals(pinCover, withPin.resolvedLikesCover)

        val withoutPin = AppUiState(
            pins = emptyList(),
            likesCover = apiCover,
            collection = CollectionUiState(data = UserCollection(likesCover = colCover)),
        )
        assertEquals(apiCover, withoutPin.resolvedLikesCover)

        val onlyCol = AppUiState(
            pins = emptyList(),
            likesCover = null,
            collection = CollectionUiState(data = UserCollection(likesCover = colCover)),
        )
        assertEquals(colCover, onlyCol.resolvedLikesCover)

        assertNull(AppUiState().resolvedLikesCover)
    }

    @Test
    fun waveAnimationStyleDefaultsToOriginalAndSwitchesToAura() = runTest {
        val engine = MockEngine {
            respond("""{"result":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val api = YaMusicApi(HttpClient(engine))
        val store = AppStore(api = api, scope = backgroundScope)

        assertEquals(WaveAnimationStyle.Original, store.state.value.waveAnimationStyle)
        store.setWaveAnimationStyle(WaveAnimationStyle.Aura)
        assertEquals(WaveAnimationStyle.Aura, store.state.value.waveAnimationStyle)
        store.setWaveAnimationStyle(WaveAnimationStyle.Original)
        assertEquals(WaveAnimationStyle.Original, store.state.value.waveAnimationStyle)
        api.close()
    }

    @Test
    fun vibeWorkerTriggerLikeFlashesCirclesAndDecaysToZero() {
        val state = VibeWorkerState(initialTime = 1.0)
        val uniforms = VibeUniforms()
        state.step(40.0, uniforms)
        assertEquals(0f, uniforms.react[0])

        state.triggerLike()
        repeat(8) { state.step(40.0, uniforms) } // 320ms: all 3 circles triggered
        assertTrue(uniforms.react[0] > 0.1f, "Expected circle 0 react > 0.1, got ${uniforms.react[0]}")
        assertTrue(uniforms.react[1] > 0.05f, "Expected circle 1 react > 0.05, got ${uniforms.react[1]}")
        assertTrue(uniforms.react[2] > 0.01f, "Expected circle 2 react > 0.01, got ${uniforms.react[2]}")

        repeat(50) { state.step(40.0, uniforms) } // +2000ms: all timers fired and decayed
        assertTrue(uniforms.react[0] < 0.01f, "Expected circle 0 react decayed, got ${uniforms.react[0]}")
        assertTrue(uniforms.react[1] < 0.01f, "Expected circle 1 react decayed, got ${uniforms.react[1]}")
        assertTrue(uniforms.react[2] < 0.01f, "Expected circle 2 react decayed, got ${uniforms.react[2]}")
    }

    @Test
    fun likesCoverFallsBackToPlainPlaylistEndpointWhenRichTracksFails() = runTest {
        val coverUri = "avatars.yandex.net/get-music-misc/28592/fallback-heart/%%"
        val engine = MockEngine { request ->
            val rawUrl = request.url.toString()
            if (rawUrl.contains("rich-tracks=false")) {
                respond("""{"error":{"message":"unsupported"}}""", HttpStatusCode.BadRequest, headersOf(HttpHeaders.ContentType, "application/json"))
            } else {
                respond(
                    """{"result":{"cover":{"uri":"$coverUri"}}}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        }
        val api = YaMusicApi(HttpClient(engine))
        assertEquals(coverUri, api.likesCover("42"))
        api.close()
    }
}
