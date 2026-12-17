package com.yawave.app.ui.state

import androidx.compose.ui.unit.sp
import com.yawave.app.network.LandingParser
import com.yawave.app.network.YaMusicApi
import com.yawave.app.ui.components.albumFromTargetOrNull
import com.yawave.app.ui.components.isNonMusicAlbumCard
import com.yawave.app.ui.theme.YaWaveTypography
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

class UiPolishFixesTest {

    private fun mockApi(handler: (String) -> Pair<HttpStatusCode, String>): YaMusicApi {
        val engine = MockEngine { request ->
            val (status, body) = handler(request.url.encodedPath)
            respond(
                content = body,
                status = status,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        return YaMusicApi(client = HttpClient(engine))
    }

    @Test
    fun chartLoadsFullTrackListInsteadOfTenTrackLandingPreview() = runTest {
        val fullTracksJson = (1..25).joinToString(",") { i ->
            """{"track":{"id":"t$i","title":"Track $i","durationMs":180000},"chart":{"position":$i,"progress":"same"}}"""
        }
        val previewTracksJson = (1..10).joinToString(",") { i ->
            """{"track":{"id":"p$i","title":"Preview $i","durationMs":180000},"chart":{"position":$i,"progress":"same"}}"""
        }
        val requestedPaths = mutableListOf<String>()
        val api = mockApi { path ->
            requestedPaths += path
            when {
                path.endsWith("/landing3/chart") -> HttpStatusCode.OK to """{"result":{"chart":{"tracks":[$fullTracksJson]}}}"""
                path.endsWith("/landing/block/chart") -> HttpStatusCode.OK to """{"chart":{"tracks":[$previewTracksJson]}}"""
                else -> HttpStatusCode.NotFound to """{"error":"not-found"}"""
            }
        }
        val store = AppStore(api = api, scope = backgroundScope)
        store.openTarget("chart", "Чарт")
        val settled = store.state.first { !it.chart.loading && it.chart.tracks.size == 25 }
        assertEquals(25, settled.chart.tracks.size)
        assertEquals("t1", settled.chart.tracks.first().track.id)
        assertEquals("t25", settled.chart.tracks.last().track.id)
        assertTrue(requestedPaths.none { it == "/chart" }, "Must not hit guaranteed-404 /chart endpoint")
        api.close()
    }

    @Test
    fun collectionSectionLoadsAlbumsAndPlaylistsTabs() = runTest {
        val api = mockApi { path ->
            when {
                path.contains("/landing-blocks/collection/albums-liked-and-albums-presaved") -> HttpStatusCode.OK to """
                    {
                      "tabs": [
                        {
                          "title": "Понравившиеся",
                          "items": [
                            {"data": {"album": {"id": 101, "title": "Album A", "artists": [{"id": 1, "name": "Artist 1"}]}}}
                          ]
                        },
                        {
                          "title": "Пресейвы",
                          "items": [
                            {"data": {"album": {"id": 102, "title": "Album B", "artists": [{"id": 2, "name": "Artist 2"}]}}}
                          ]
                        }
                      ]
                    }
                """.trimIndent()
                else -> HttpStatusCode.OK to """{"result":{}}"""
            }
        }
        val store = AppStore(api = api, scope = backgroundScope)
        store.openCollectionSection("albums-liked-and-albums-presaved", "Любимые альбомы")
        val settled = store.state.first { !it.collectionSection.loading && it.collectionSection.tabs.size == 2 }
        assertIs<AppRoute.CollectionSection>(settled.route)
        assertEquals("Любимые альбомы", settled.collectionSection.title)
        assertEquals("Album A", settled.collectionSection.tabs[0].second.single().title)
        assertEquals("Album B", settled.collectionSection.tabs[1].second.single().title)

        store.selectCollectionSectionTab(1)
        assertEquals(1, store.state.value.collectionSection.selectedTab)
        api.close()
    }

    @Test
    fun concertParserExtractsMinPriceFromConcertsArray() {
        val json = Json.parseToJsonElement(
            """
            {
              "concerts": [
                {
                  "id": "c1",
                  "concertTitle": "Сова",
                  "contentRating": "12+",
                  "city": "Чебоксары",
                  "datetime": "2026-12-21T19:00:00+03:00",
                  "minPrice": {"value": 2000, "currencySymbol": "₽"}
                }
              ]
            }
            """.trimIndent(),
        )
        val block = LandingParser.parseBlock("CONCERTS_BIG", json)
        assertEquals(1, block.cards.size)
        val card = block.cards.single()
        assertEquals("Сова", card.title)
        assertEquals("Концерт • 12+", card.subtitle)
        assertEquals("Чебоксары", card.sub2)
        assertEquals("от 2\u2008000 ₽", card.extra)
        assertEquals(Triple("дек", "21", "пн"), card.date)
    }

    @Test
    fun typographyLineHeightsAreTightAndValid() {
        val typo = YaWaveTypography()
        assertTrue(typo.fontLineHeightLabelM <= 18.sp, "LabelM lineHeight should be tight")
        assertTrue(typo.fontLineHeightLabelS <= 16.sp, "LabelS lineHeight should be tight")
        assertTrue(typo.fontLineHeightLabelXs >= typo.fontSizeLabelXs, "LabelXs lineHeight must be >= fontSize")
        assertTrue(typo.fontLineHeightLabelL <= 20.sp, "LabelL lineHeight should be tight")
    }

    @Test
    fun concertItemPreservesNestedPriceAndIgnoresZeroPrice() {
        val json = Json.parseToJsonElement(
            """
            {
              "items": [
                {
                  "type": "concert_item",
                  "data": {
                    "concert": {
                      "id": "c1",
                      "concertTitle": "Lizer",
                      "city": "Чебоксары",
                      "minPrice": {"value": 1950, "currencySymbol": "₽"}
                    }
                  }
                },
                {
                  "type": "concert_item",
                  "data": {
                    "concert": {
                      "id": "c2",
                      "concertTitle": "Free Show",
                      "city": "Москва"
                    },
                    "minPrice": {"value": 0, "currencySymbol": "₽"}
                  }
                }
              ]
            }
            """.trimIndent(),
        )
        val block = LandingParser.parseBlock("CONCERTS_GRID", json)
        assertEquals(2, block.cards.size)
        assertEquals("от 1\u2008950 ₽", block.cards[0].extra)
        assertEquals("", block.cards[1].extra)
    }

    @Test
    fun nonMusicAlbumCardMatchesSubcategoriesAndKinds() {
        assertTrue(isNonMusicAlbumCard("album:1", skeletonId = "non_music"))
        assertTrue(isNonMusicAlbumCard("album:2", skeletonId = "nm-category:podcasts"))
        assertTrue(isNonMusicAlbumCard("album:3", kind = "podcast"))
        assertTrue(isNonMusicAlbumCard("album:4", kind = "audiobook"))
        assertFalse(isNonMusicAlbumCard("album:5", kind = "album", skeletonId = "main"))
        assertFalse(isNonMusicAlbumCard("playlist:1:2", kind = "podcast", skeletonId = "non_music"))
    }

    @Test
    fun albumFromTargetOrNullExtractsAlbumMetadataAndRejectsInvalidTargets() {
        val album = albumFromTargetOrNull(
            target = "album:42",
            title = "Test Album",
            artists = "Test Artist",
            covers = listOf("", "https://example.com/cover.jpg"),
            explicit = true,
        )
        assertEquals("42", album?.id)
        assertEquals("Test Album", album?.title)
        assertEquals("Test Artist", album?.artists)
        assertEquals("https://example.com/cover.jpg", album?.cover)
        assertEquals(true, album?.explicit)

        assertEquals(null, albumFromTargetOrNull(target = "album:", title = "Empty"))
        assertEquals(null, albumFromTargetOrNull(target = "playlist:1:2", title = "Playlist"))
    }
}
