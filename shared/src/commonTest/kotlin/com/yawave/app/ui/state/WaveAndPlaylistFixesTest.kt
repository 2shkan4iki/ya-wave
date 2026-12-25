package com.yawave.app.ui.state

import com.yawave.app.network.JsonParsers
import com.yawave.app.network.LandingParser
import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountInfo
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.Album
import com.yawave.app.network.model.Playlist
import com.yawave.app.network.model.RgbColor
import com.yawave.app.network.model.WAVE
import com.yawave.app.network.model.WheelItem
import com.yawave.app.network.wheel
import com.yawave.app.ui.components.resolveCoverUrl
import com.yawave.app.ui.screens.isLikesListPage
import com.yawave.app.ui.screens.isOwnLikesListPage
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

@OptIn(ExperimentalCoroutinesApi::class)
class WaveAndPlaylistFixesTest {

    private fun mockApi(
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        onRequest: (String) -> Pair<HttpStatusCode, String>,
    ): YaMusicApi {
        val engine = MockEngine.create {
            this.dispatcher = dispatcher
            addHandler { req ->
                val (status, body) = onRequest(req.url.encodedPath)
                respond(
                    content = body,
                    status = status,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        }
        return YaMusicApi(HttpClient(engine), protectionGuard = ApiProtectionGuard(sleepMs = {}))
    }

    @Test
    fun resolveCoverUrlResolvesYandexWheelTemplatesAndHandlesEdgeCases() {
        assertEquals(
            "https://avatars.yandex.net/get-music-misc/28592/wave-agent/200x200",
            resolveCoverUrl("avatars.yandex.net/get-music-misc/28592/wave-agent/%%", 200),
        )
        assertEquals(
            "https://avatars.yandex.net/get-music-content/123/abc/100x100",
            resolveCoverUrl("https://avatars.yandex.net/get-music-content/123/abc/%%", 100),
        )
        assertEquals(
            "https://avatars.yandex.net/get-music-misc/28592/wave-agent/200x200",
            resolveCoverUrl("//avatars.yandex.net/get-music-misc/28592/wave-agent/%%", 200),
        )
        assertEquals(
            "https://example.com/direct.png",
            resolveCoverUrl("https://example.com/direct.png", 200),
        )
        assertNull(resolveCoverUrl(null, 200))
        assertNull(resolveCoverUrl("", 200))
        assertNull(resolveCoverUrl("   ", 200))
    }

    @Test
    fun loadWaveLoadsBothWheelAndWaveSettings() = runTest {
        val paths = mutableListOf<String>()
        val api = mockApi { path ->
            paths += path
            when {
                path.endsWith("/wheel/new") -> HttpStatusCode.OK to """
                    {"items":[{"description":"Под настроение","data":{"wave":{"name":"Бодрое","seeds":["mood:happy"]},"agent":{"cover":{"uri":"avatars.yandex.net/get-music-misc/1/icon/%%"},"entity":{"type":"wave"}}}}]}
                """.trimIndent()
                path.endsWith("/rotor/wave/settings") -> HttpStatusCode.OK to """
                    {"result":{"settingRestrictions":{"diversity":{"name":"Характер","possibleValues":[{"name":"Любимое","serializedSeed":"settingDiversity:favorite","unspecified":false}]}}}}
                """.trimIndent()
                else -> HttpStatusCode.OK to """{"result":{}}"""
            }
        }
        val store = AppStore(api = api, scope = backgroundScope)

        store.loadWave()
        val settled = store.state.first { !it.wave.loading && !it.wave.settingsLoading && it.wave.settingGroups.isNotEmpty() }

        assertTrue(paths.any { it.endsWith("/wheel/new") })
        assertTrue(paths.any { it.endsWith("/rotor/wave/settings") })
        assertEquals(1, settled.wave.wheel.size)
        assertEquals(1, settled.wave.settingGroups.size)
        assertEquals("Характер", settled.wave.settingGroups.first().name)
        assertNull(settled.wave.settingsError)
        api.close()
    }

    @Test
    fun loadWaveSettingsRecordsErrorOnFailure() = runTest {
        val api = mockApi { path ->
            if (path.endsWith("/rotor/wave/settings")) {
                HttpStatusCode.BadRequest to """{"error":"bad_request"}"""
            } else {
                HttpStatusCode.OK to """{"result":{}}"""
            }
        }
        val store = AppStore(api = api, scope = backgroundScope)

        store.loadWaveSettings()
        val settled = store.state.first { !it.wave.settingsLoading && it.wave.settingsError != null }

        assertTrue(settled.wave.settingGroups.isEmpty())
        assertNotNull(settled.wave.settingsError)
        api.close()
    }

    @Test
    fun likesPlaylistKind3CannotBeEditedOrDeletedEvenWhenOpenedByTarget() = runTest {
        val paths = mutableListOf<String>()
        val api = mockApi { path ->
            paths += path
            when {
                path.endsWith("/users/42/playlists/3") -> HttpStatusCode.OK to """
                    {"result":{"uid":42,"kind":3,"title":"Мне нравится","description":"","owner":{"uid":42,"name":"User"},"tracks":[]}}
                """.trimIndent()
                path.endsWith("/users/42/playlists/1001") -> HttpStatusCode.OK to """
                    {"result":{"uid":42,"kind":1001,"title":"Мой плейлист","description":"","owner":{"uid":42,"name":"User"},"tracks":[]}}
                """.trimIndent()
                else -> HttpStatusCode.OK to """{"result":{}}"""
            }
        }
        val account = AccountStatusResult(account = AccountInfo(uid = 42L, login = "user"))
        val store = AppStore(api = api, scope = backgroundScope, initialAccount = account)

        // Open likes via playlist:42:3 -> must load and NOT be editable
        store.openTarget("playlist:42:3", "Мне нравится")
        val likesState = store.state.first { it.listPage.target == "playlist:42:3" && !it.listPage.loading }
        assertNotNull(likesState.listPage.playlist, "Likes playlist should load: error=${likesState.listPage.error}")
        assertFalse(likesState.listPage.isOwnPlaylist, "Likes playlist (kind 3) must not be editable")

        // Attempting to open EditPlaylist modal or edit/delete kind 3 must be blocked
        val likesPl = Playlist(uid = "42", kind = "3", title = "Мне нравится")
        store.openModal(ActiveModal.EditPlaylist(likesPl))
        assertNull(store.state.value.activeModal, "EditPlaylist modal must not open for kind 3")

        val beforeMutationPaths = paths.size
        store.editPlaylist("42", "3", "Новое имя", "Описание")
        store.deleteUserPlaylist("42", "3")
        assertEquals(beforeMutationPaths, paths.size, "No API mutation should be sent for kind 3")

        // Normal user playlist kind 1001 -> must load and be editable
        store.openTarget("playlist:42:1001", "Мой плейлист")
        val ownState = store.state.first { it.listPage.target == "playlist:42:1001" && !it.listPage.loading }
        assertNotNull(ownState.listPage.playlist, "Own playlist should load: error=${ownState.listPage.error}")
        assertTrue(ownState.listPage.isOwnPlaylist, "Regular own playlist should be editable")
        api.close()
    }

    @Test
    fun isLikesListPageDoesNotMatchNonPlaylistTargetsEndingWithColon3() {
        assertTrue(isLikesListPage("likes", null))
        assertTrue(isLikesListPage("playlist:42:3", null))
        assertTrue(isLikesListPage("playlist:42:999", "3"))
        assertFalse(isLikesListPage("album:3", null))
        assertFalse(isLikesListPage("artist-tracks:3", null))
        assertFalse(isLikesListPage("playlist:3", null))
        assertFalse(isLikesListPage("playlist::3", null))
        assertFalse(isLikesListPage("playlist:42:1003", "1003"))
    }

    @Test
    fun toggleWaveSettingIsSingleSelectPerGroupAndClearsOnUnspecifiedOption() = runTest {
        val api = mockApi { path ->
            if (path.endsWith("/rotor/wave/settings")) {
                HttpStatusCode.OK to """
                    {
                      "result": {
                        "settingRestrictions": {
                          "diversity": {
                            "name": "Характер",
                            "possibleValues": [
                              {"name": "По умолчанию", "serializedSeed": "settingDiversity:default", "unspecified": true},
                              {"name": "Любимое", "serializedSeed": "settingDiversity:favorite", "unspecified": false},
                              {"name": "Незнакомое", "serializedSeed": "settingDiversity:discover", "unspecified": false}
                            ]
                          }
                        }
                      }
                    }
                """.trimIndent()
            } else {
                HttpStatusCode.OK to """{"result":{}}"""
            }
        }
        val store = AppStore(api = api, scope = backgroundScope)
        store.loadWaveSettings()
        store.state.first { !it.wave.settingsLoading && it.wave.settingGroups.isNotEmpty() }

        store.toggleWaveSetting("settingDiversity:favorite")
        assertEquals(setOf("settingDiversity:favorite"), store.state.value.wave.selectedSettings)

        // Selecting another option in the same group replaces the previous one
        store.toggleWaveSetting("settingDiversity:discover")
        assertEquals(setOf("settingDiversity:discover"), store.state.value.wave.selectedSettings)

        // Selecting the unspecified ("any") option clears that group's selection
        store.toggleWaveSetting("settingDiversity:default")
        assertTrue(store.state.value.wave.selectedSettings.isEmpty())
        api.close()
    }

    @Test
    fun likesListPageUsesOfficialYandexCoverNotTrackMosaic() = runTest {
        val officialCover = "avatars.yandex.net/get-music-misc/28592/likes-cover/%%"
        val api = mockApi { path ->
            when {
                path.endsWith("/users/42/playlists/3") -> HttpStatusCode.OK to """
                    {"result":{"uid":42,"kind":3,"title":"Мне нравится","cover":{"type":"pic","uri":"$officialCover"},"tracks":[]}}
                """.trimIndent()
                path.endsWith("/users/42/likes/tracks") -> HttpStatusCode.OK to """
                    {"result":{"library":{"tracks":[{"id":"1"},{"id":"2"},{"id":"3"},{"id":"4"}]}}}
                """.trimIndent()
                path.endsWith("/tracks") -> HttpStatusCode.OK to """
                    {"result":[
                      {"id":"1","title":"T1","coverUri":"avatars.yandex.net/get-music-content/1/t1/%%"},
                      {"id":"2","title":"T2","coverUri":"avatars.yandex.net/get-music-content/1/t2/%%"},
                      {"id":"3","title":"T3","coverUri":"avatars.yandex.net/get-music-content/1/t3/%%"},
                      {"id":"4","title":"T4","coverUri":"avatars.yandex.net/get-music-content/1/t4/%%"}
                    ]}
                """.trimIndent()
                else -> HttpStatusCode.OK to """{"result":{}}"""
            }
        }
        val account = AccountStatusResult(account = AccountInfo(uid = 42L, login = "user"))
        val store = AppStore(api = api, scope = backgroundScope, initialAccount = account)

        store.openTarget("likes", "Мне нравится")
        val settled = store.state.first { it.listPage.target == "likes" && !it.listPage.loading }

        assertEquals(4, settled.listPage.tracks.size)
        assertEquals(listOf(officialCover), settled.listPage.covers)
        assertEquals(officialCover, settled.likesCover)
        assertEquals(officialCover, settled.resolvedLikesCover)
        api.close()
    }

    @Test
    fun likesListPageDoesNotFallBackToTrackCoversWhenOfficialCoverUnavailable() = runTest {
        val api = mockApi { path ->
            when {
                path.endsWith("/users/42/playlists/3") -> HttpStatusCode.InternalServerError to """{"error":"server_error"}"""
                path.endsWith("/users/42/likes/tracks") -> HttpStatusCode.OK to """
                    {"result":{"library":{"tracks":[{"id":"1"},{"id":"2"},{"id":"3"},{"id":"4"}]}}}
                """.trimIndent()
                path.endsWith("/tracks") -> HttpStatusCode.OK to """
                    {"result":[
                      {"id":"1","title":"T1","coverUri":"avatars.yandex.net/get-music-content/1/t1/%%"},
                      {"id":"2","title":"T2","coverUri":"avatars.yandex.net/get-music-content/1/t2/%%"},
                      {"id":"3","title":"T3","coverUri":"avatars.yandex.net/get-music-content/1/t3/%%"},
                      {"id":"4","title":"T4","coverUri":"avatars.yandex.net/get-music-content/1/t4/%%"}
                    ]}
                """.trimIndent()
                else -> HttpStatusCode.OK to """{"result":{}}"""
            }
        }
        val account = AccountStatusResult(account = AccountInfo(uid = 42L, login = "user"))
        val store = AppStore(api = api, scope = backgroundScope, initialAccount = account)

        store.openTarget("likes", "Мне нравится")
        val settled = store.state.first { it.listPage.target == "likes" && !it.listPage.loading }

        assertEquals(4, settled.listPage.tracks.size)
        assertTrue(settled.listPage.covers.isEmpty(), "Likes page must not display track mosaic covers")
        assertNull(settled.likesCover)
        api.close()
    }

    @Test
    fun parseAlbumReadsAverageColorAndAllowsMissingColor() {
        val colored = JsonParsers.parseAlbum(Json.parseToJsonElement(
            """{"id":9001,"title":"Album","derivedColors":{"average":"#123456"}}""",
        ))
        assertNotNull(colored)
        assertEquals(RgbColor(18, 52, 86), colored.color)

        val withoutColor = JsonParsers.parseAlbum(Json.parseToJsonElement(
            """{"id":9002,"title":"Album"}""",
        ))
        assertNotNull(withoutColor)
        assertNull(withoutColor.color)
    }

    @Test
    fun parsePlaylistKind3IgnoresMosaicItemsUriAndKeepsOfficialCover() {
        val likesWithMosaicAndOg = Json.parseToJsonElement(
            """{"uid":42,"kind":3,"title":"Мне нравится","cover":{"type":"mosaic","itemsUri":["a","b","c","d"]},"ogImage":"avatars.yandex.net/get-music-misc/og/%%"}""",
        )
        val parsedLikesOg = JsonParsers.parsePlaylist(likesWithMosaicAndOg)
        assertNotNull(parsedLikesOg)
        assertEquals(listOf("avatars.yandex.net/get-music-misc/og/%%"), parsedLikesOg.covers)

        val likesWithMosaicOnly = Json.parseToJsonElement(
            """{"uid":42,"kind":3,"title":"Мне нравится","cover":{"type":"mosaic","itemsUri":["a","b","c","d"]}}""",
        )
        val parsedLikesEmpty = JsonParsers.parsePlaylist(likesWithMosaicOnly)
        assertNotNull(parsedLikesEmpty)
        assertTrue(parsedLikesEmpty.covers.isEmpty())

        val regularMosaic = Json.parseToJsonElement(
            """{"uid":42,"kind":1001,"title":"Мой плейлист","cover":{"type":"mosaic","itemsUri":["a","b","c","d"]}}""",
        )
        val parsedRegular = JsonParsers.parsePlaylist(regularMosaic)
        assertNotNull(parsedRegular)
        assertEquals(listOf("a", "b", "c", "d"), parsedRegular.covers)
    }

    @Test
    fun bootstrapFetchesOfficialLikesCover() = runTest {
        val officialCover = "avatars.yandex.net/get-music-misc/28592/likes-heart/%%"
        val api = mockApi { path ->
            when {
                path.endsWith("/users/42/playlists/3") -> HttpStatusCode.OK to """
                    {"result":{"uid":42,"kind":3,"title":"Мне нравится","cover":{"type":"pic","uri":"$officialCover"}}}
                """.trimIndent()
                else -> HttpStatusCode.OK to """{"result":{}}"""
            }
        }
        val account = AccountStatusResult(account = AccountInfo(uid = 42L, login = "user"))
        val store = AppStore(api = api, scope = backgroundScope, initialAccount = account)

        store.bootstrap()
        val settled = store.state.first { it.likesCover != null }

        assertEquals(officialCover, settled.likesCover)
        assertEquals(officialCover, settled.resolvedLikesCover)
        api.close()
    }

    @Test
    fun likesAndHistoryBlockDoesNotAppendTrackCoversToFavoritesCard() {
        val officialCover = "avatars.yandex.net/get-music-misc/28592/likes-heart/%%"
        val blockJson = Json.parseToJsonElement(
            """
            {
              "favorites": {
                "title": "Мне нравится",
                "count": 42,
                "cover": { "uri": "$officialCover" },
                "trackCovers": [
                  { "uri": "avatars.yandex.net/get-music-content/1/t1/%%" },
                  { "uri": "avatars.yandex.net/get-music-content/1/t2/%%" },
                  { "uri": "avatars.yandex.net/get-music-content/1/t3/%%" },
                  { "uri": "avatars.yandex.net/get-music-content/1/t4/%%" }
                ]
              }
            }
            """.trimIndent(),
        )
        val block = LandingParser.parseBlock("LIKES_AND_HISTORY", blockJson)
        assertEquals(1, block.cards.size)
        val fav = block.cards.first()
        assertEquals("likes", fav.target)
        assertEquals(listOf(officialCover), fav.covers)

        val noOfficialJson = Json.parseToJsonElement(
            """
            {
              "favorites": {
                "title": "Мне нравится",
                "count": 42,
                "trackCovers": [
                  { "uri": "avatars.yandex.net/get-music-content/1/t1/%%" },
                  { "uri": "avatars.yandex.net/get-music-content/1/t2/%%" },
                  { "uri": "avatars.yandex.net/get-music-content/1/t3/%%" },
                  { "uri": "avatars.yandex.net/get-music-content/1/t4/%%" }
                ]
              }
            }
            """.trimIndent(),
        )
        val blockNoCover = LandingParser.parseBlock("LIKES_AND_HISTORY", noOfficialJson)
        assertTrue(blockNoCover.cards.first().covers.isEmpty())
    }

    @Test
    fun playlistKind3DoesNotMakeRedundantLikesCoverRequestWhenCoverMissing() = runTest {
        var playlist3Requests = 0
        val api = mockApi { path ->
            when {
                path.endsWith("/users/42/playlists/3") -> {
                    playlist3Requests += 1
                    HttpStatusCode.OK to """
                        {"result":{"uid":42,"kind":3,"title":"Мне нравится","cover":{"type":"mosaic","itemsUri":["a","b","c","d"]},"tracks":[]}}
                    """.trimIndent()
                }
                else -> HttpStatusCode.OK to """{"result":{}}"""
            }
        }
        val account = AccountStatusResult(account = AccountInfo(uid = 42L, login = "user"))
        val store = AppStore(api = api, scope = backgroundScope, initialAccount = account)

        store.openTarget("playlist:42:3", "Мне нравится")
        val settled = store.state.first { it.listPage.target == "playlist:42:3" && !it.listPage.loading }

        assertEquals(1, playlist3Requests, "Should not fetch /users/42/playlists/3 a second time")
        assertTrue(settled.listPage.covers.isEmpty())
        api.close()
    }

    @Test
    fun parsePinTreatsBlankCoverUriAsNull() {
        val pinJson = Json.parseToJsonElement(
            """{"type":"playlist_item","data":{"uid":42,"kind":3,"title":"Мне нравится","cover":{"uri":"   "}}}""",
        )
        val pin = JsonParsers.parsePin(pinJson)
        assertNotNull(pin)
        assertEquals("playlist:42:3", pin.target)
        assertNull(pin.cover)
    }

    @Test
    fun playWaveReplenishesQueueFromRotorSessionAndAdvances() = runTest {
        val paths = mutableListOf<String>()
        var nextCalls = 0
        val api = mockApi(StandardTestDispatcher(testScheduler)) { path ->
            paths += path
            when {
                path.endsWith("/rotor/session/new") -> HttpStatusCode.OK to """
                    {
                      "radioSessionId": "sess-42",
                      "batchId": "b1",
                      "sequence": [
                        {"track": {"id": "t1", "title": "Track 1", "durationMs": 180000}},
                        {"track": {"id": "t2", "title": "Track 2", "durationMs": 180000}},
                        {"track": {"id": "t3", "title": "Track 3", "durationMs": 180000}},
                        {"track": {"id": "t4", "title": "Track 4", "durationMs": 180000}}
                      ]
                    }
                """.trimIndent()
                path.endsWith("/rotor/session/sess-42/tracks") -> {
                    nextCalls += 1
                    HttpStatusCode.OK to """
                        {
                          "batchId": "b2",
                          "sequence": [
                            {"track": {"id": "t5", "title": "Track 5", "durationMs": 180000}},
                            {"track": {"id": "t6", "title": "Track 6", "durationMs": 180000}}
                          ]
                        }
                    """.trimIndent()
                }
                else -> HttpStatusCode.OK to """{"result":{}}"""
            }
        }
        val store = AppStore(api = api, scope = backgroundScope)

        try {
            store.playWave(listOf("user:onyourwave"))
            runCurrent()
            val initial = store.state.value
            assertEquals(4, initial.player.queue.size)
            assertTrue(initial.player.isWaveQueue)
            assertEquals(0, initial.player.index)
            assertEquals(0, nextCalls, "Should not fetch next batch while >2 tracks remain")

            // Advance to index 1 -> remaining tracks = 2 -> triggers /rotor/session/sess-42/tracks
            store.nextTrack()
            runCurrent()
            val replenished = store.state.value
            assertEquals(6, replenished.player.queue.size)
            assertEquals(1, nextCalls)
            assertTrue(paths.any { it.endsWith("/rotor/session/sess-42/tracks") })
            assertEquals(listOf("t1", "t2", "t3", "t4", "t5", "t6"), replenished.player.queue.map { it.id })
            assertEquals(1, replenished.player.index)
        } finally {
            store.release()
            api.close()
        }
    }

    @Test
    fun toggleLikeAlbumPlaylistAndPlayTrailerWork() = runTest {
        val paths = mutableListOf<String>()
        val api = mockApi { path ->
            paths += path
            when {
                path.endsWith("/albums/99/with-tracks") -> HttpStatusCode.OK to """
                    {"result":{"id":99,"title":"HYPERPOP ATTACK","likesCount":4409,"artists":[{"id":1,"name":"Midix"}],"volumes":[[{"id":"a1","title":"Позвони мне","durationMs":150000}]]}}
                """.trimIndent()
                path.endsWith("/albums/99/trailer") -> HttpStatusCode.OK to """
                    {"trailer":{"title":"Трейлер альбома","tracks":[{"id":"tr1","title":"Trailer 1","durationMs":30000}]}}
                """.trimIndent()
                path.endsWith("/pins") -> HttpStatusCode.OK to """{"result":{"pins":[]}}"""
                else -> HttpStatusCode.OK to """{"result":{}}"""
            }
        }
        val account = AccountStatusResult(account = AccountInfo(uid = 42L, login = "user"))
        val store = AppStore(api = api, scope = backgroundScope, initialAccount = account)

        store.openTarget("album:99", "HYPERPOP ATTACK")
        val albumState = store.state.first { it.listPage.album?.id == "99" }
        assertEquals(4409L, albumState.listPage.album?.likes)

        val album = albumState.listPage.album!!
        store.toggleLikeAlbum(album)
        val afterLike = store.state.first { "99" in it.likedAlbumIds && it.toast == "Альбом добавлен в коллекцию" }
        assertEquals(4410L, afterLike.listPage.album?.likes)
        assertTrue(paths.any { it.endsWith("/users/42/likes/albums/add-multiple") })

        val pl = Playlist(uid = "42", kind = "1001", title = "Просто кайф")
        store.toggleLikePlaylist(pl)
        store.state.first { "playlist:42:1001" in it.likedPlaylistKeys && it.toast == "Плейлист добавлен в коллекцию" }
        assertTrue(paths.any { it.endsWith("/users/42/likes/playlists/add-multiple") })

        store.playTrailer("albums/99", "HYPERPOP ATTACK")
        val trailerState = store.state.first { it.player.sourceHeader == "Трейлер" }
        assertEquals(listOf("tr1"), trailerState.player.queue.map { it.id })

        store.togglePin("likes")
        store.state.first { it.toast == "Закреплено в боковом меню" }
        assertTrue(paths.any { it.endsWith("/pin/playlist") })
        api.close()
    }

    @Test
    fun chartWebTargetAndDirectChartLoadWork() = runTest {
        assertEquals("chart", LandingParser.webTarget("/chart"))
        assertEquals("chart", LandingParser.webTarget("https://music.yandex.ru/chart"))
        assertEquals("chart", LandingParser.webTarget("/chart/tracks"))

        val api = mockApi { path ->
            when {
                path.endsWith("/landing/block/chart") -> HttpStatusCode.OK to """
                    {"chart":{"tracks":[{"track":{"id":"c1","title":"Hit 1","durationMs":180000},"chart":{"position":1,"progress":"up"}}]}}
                """.trimIndent()
                else -> HttpStatusCode.InternalServerError to """{"error":"boom"}"""
            }
        }
        val store = AppStore(api = api, scope = backgroundScope)
        store.openTarget("chart", "Чарт")
        val settled = store.state.first { !it.chart.loading && it.chart.tracks.isNotEmpty() }
        assertEquals(1, settled.chart.tracks.size)
        assertEquals("c1", settled.chart.tracks.first().track.id)
        assertEquals(1, settled.chart.tracks.first().position)
        api.close()
    }

    @Test
    fun searchHistoryLoadsTracksAndCards() = runTest {
        val api = mockApi { path ->
            when {
                path.endsWith("/users/42/search-history") -> HttpStatusCode.OK to """
                    {"result":[
                      {"type":"track","track":{"id":"t1","title":"Imbalance","durationMs":150000}},
                      {"type":"artist","artist":{"id":"77","name":"Alena"}}
                    ]}
                """.trimIndent()
                else -> HttpStatusCode.OK to """{"result":{}}"""
            }
        }
        val account = AccountStatusResult(account = AccountInfo(uid = 42L, login = "user"))
        val store = AppStore(api = api, scope = backgroundScope, initialAccount = account)

        store.selectSearchTab(1)
        val settled = store.state.first { !it.search.historyLoading && it.search.historyTracks.isNotEmpty() }
        assertEquals(listOf("t1"), settled.search.historyTracks.map { it.id })
        assertEquals(listOf("Alena"), settled.search.historyCards.map { it.title })
        assertTrue(settled.search.historyCards.first().round)
        api.close()
    }

    @Test
    fun foreignLikesPlaylistIsTreatedAsRegularPlaylist() {
        assertTrue(isOwnLikesListPage("likes", null, null, "42"))
        assertTrue(isOwnLikesListPage("playlist:42:3", "42", "3", "42"))
        assertFalse(isOwnLikesListPage("playlist:999:3", "999", "3", "42"))
        assertFalse(isOwnLikesListPage("playlist:999:3", null, null, "42"))
        assertFalse(isOwnLikesListPage("playlist:42:1001", "42", "1001", "42"))
    }

    @Test
    fun wheelItemPresetIconDetectionDistinguishesPresetsFromPhotos() {
        // Preset icons that should be tinted with the active accent color
        assertTrue(
            WheelItem(
                name = "Назад к привычному",
                cover = "avatars.yandex.net/get-music-misc/28592/back/%%",
                seeds = listOf(WAVE),
            ).isPresetIcon(),
        )
        assertTrue(
            WheelItem(
                name = "Встряхнуть Мою волну",
                cover = "avatars.yandex.net/get-music-misc/28592/reshuffle/%%",
                seeds = listOf("diversity:reshuffle"),
            ).isPresetIcon(),
        )
        assertFalse(
            WheelItem(
                name = "Незнакомое",
                cover = "avatars.yandex.net/get-music-misc/28592/discover/%%",
                seeds = listOf("diversity:discover"),
            ).isPresetIcon(),
        )
        assertTrue(
            WheelItem(
                name = "Особый пресет",
                cover = "avatars.yandex.net/get-music-misc/28592/custom/%%",
                controlAccent = true,
                entityType = "wave",
                seeds = listOf("mood:energy"),
            ).isPresetIcon(),
        )

        // Photo covers and non-control waves that must NOT be tinted solid accent
        assertFalse(
            WheelItem(
                name = "Артист",
                cover = "avatars.yandex.net/get-music-content/1/artist/%%",
                round = true,
                controlAccent = true,
                entityType = "artist",
                seeds = listOf("artist:123"),
            ).isPresetIcon(),
        )
        assertFalse(
            WheelItem(
                name = "Альбом",
                cover = "avatars.yandex.net/get-music-content/1/album/%%",
                entityType = "album",
                seeds = listOf("album:456"),
            ).isPresetIcon(),
        )
        assertFalse(
            WheelItem(
                name = "Плейлист",
                cover = "avatars.yandex.net/get-music-user-playlist/1/pl/%%",
                entityType = "playlist",
                seeds = listOf("playlist:42:1001"),
            ).isPresetIcon(),
        )
        assertFalse(
            WheelItem(
                name = "На двоих",
                cover = "avatars.yandex.net/get-yapic/123/%%",
                seeds = listOf("multivibe:room-1"),
            ).isPresetIcon(),
        )
        assertFalse(
            WheelItem(
                name = "Альбом с флагом акцента",
                cover = "avatars.yandex.net/get-music-content/1/album/%%",
                controlAccent = true,
                seeds = listOf("diversity:reshuffle"),
            ).isPresetIcon(),
        )
        assertFalse(
            WheelItem(
                name = "Бодрое",
                cover = "avatars.yandex.net/get-music-misc/1/mood/%%",
                entityType = "wave",
                seeds = listOf("mood:happy"),
            ).isPresetIcon(),
        )
        assertFalse(
            WheelItem(
                name = "Любимое",
                cover = "avatars.yandex.net/get-music-misc/1/favorite/%%",
                entityType = "wave",
                seeds = listOf("diversity:favorite"),
            ).isPresetIcon(),
        )
    }

    @Test
    fun wheelApiParsesEntityTypeAndControlAccent() = runTest {
        val api = mockApi { path ->
            if (path.endsWith("/wheel/new")) {
                HttpStatusCode.OK to """
                    {
                      "items": [
                        {
                          "style": "CONTROL_ACCENT",
                          "description": "По умолчанию",
                          "data": {
                            "wave": { "name": "Назад к привычному", "seeds": ["user:onyourwave"] },
                            "agent": { "cover": { "uri": "avatars.yandex.net/get-music-misc/1/back/%%" }, "entity": { "type": "wave" } }
                          }
                        },
                        {
                          "description": "Альбом",
                          "data": {
                            "wave": { "name": "Мой альбом", "seeds": ["album:42"] },
                            "agent": { "cover": { "uri": "avatars.yandex.net/get-music-content/1/alb/%%" }, "entity": { "type": "album" } }
                          }
                        }
                      ]
                    }
                """.trimIndent()
            } else {
                HttpStatusCode.OK to """{"result":{}}"""
            }
        }

        val items = api.wheel().getOrThrow()
        assertEquals(2, items.size)
        assertEquals("wave", items[0].entityType)
        assertTrue(items[0].controlAccent)
        assertTrue(items[0].isPresetIcon())
        assertEquals("album", items[1].entityType)
        assertFalse(items[1].controlAccent)
        assertFalse(items[1].isPresetIcon())
        api.close()
    }
}
