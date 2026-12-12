package com.yawave.app.network

import com.yawave.app.auth.createTokenStorage
import com.yawave.app.network.model.WAVE
import com.yawave.app.network.model.WaveSession
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * Live read-only smoke test for core API endpoints using a saved YaWave session.
 *
 * Usage:
 * `./gradlew :shared:jvmTest -DliveTest=true --tests "*YaMusicLiveSmokeTest" --rerun-tasks`
 */
class YaMusicLiveSmokeTest {

    @Test
    fun smokeTestSavedSession() = runBlocking {
        if (System.getProperty("liveTest") != "true") {
            return@runBlocking
        }

        val storage = createTokenStorage()
        val saved = storage.loadSession()
        val token = System.getenv("YAWAVE_TOKEN")?.takeIf { it.isNotBlank() }
            ?: saved?.accessToken?.takeIf { it.isNotBlank() }
            ?: error("Сохранённая сессия не найдена. Войди через `./gradlew :desktopApp:run` или передай YAWAVE_TOKEN.")

        val deviceId = storage.getOrCreateDeviceId()
        val api = YaMusicApi(
            initialToken = token,
            deviceIdProvider = { deviceId },
        )

        val failures = mutableListOf<String>()
        suspend fun <T> check(name: String, block: suspend () -> Result<T>): T? {
            val res = block()
            return res.fold(
                onSuccess = { value ->
                    println("[OK]   $name -> ${summarize(value)}")
                    value
                },
                onFailure = { err ->
                    println("[FAIL] $name -> ${err.message}")
                    failures.add("$name: ${err.message}")
                    null
                },
            )
        }

        try {
            println("=== YaWave Live API Smoke Test ===")
            val acc = check("account (/account/status)") { api.account() }
            check("about (/account/about)") { api.about() }
            check("experimentsOn (/account/experiments/details)") { api.experimentsOn() }
            check("loadGenres (/genres)") { api.loadGenres() }

            val search = check("search (/search)") { api.search("Кино") }
            check("searchSuggest (/search/suggest)") { api.searchSuggest("кино") }
            check("searchLanding") { api.searchLanding() }
            check("landingSkeleton(main)") { api.landingSkeleton("main") }

            val uid = acc?.uid
            if (uid != null) {
                check("collection") { api.collection(uid, count = 4) }
                check("pins (/pins)") { api.pins() }
                check("playlists (/users/$uid/playlists/list)") { api.playlists(uid) }
                check("likedIds (/users/$uid/likes/tracks)") { api.likedIds(uid) }
            }

            check("waveSettingGroups (/rotor/wave/settings)") { api.waveSettingGroups() }
            val batch = check("waveSession(New)") { api.waveSession(WAVE, WaveSession.New) }
            check("wheel (/wheel/new)") { api.wheel() }
            check("likedWaves (/collection/sync)") { api.likedWaves() }
            check("radioDashboard (/rotor/stations/dashboard)") { api.radioDashboard() }
            check("history (/music-history)") { api.history() }

            val sampleTrack = batch?.tracks?.firstOrNull() ?: search?.tracks?.firstOrNull()
            if (sampleTrack != null) {
                println("--- Sample track: ${sampleTrack.artists} - ${sampleTrack.title} (id=${sampleTrack.id}) ---")
                check("streamUrl(${sampleTrack.id})") { api.streamUrl(sampleTrack.id) }
                check("lyricsFor(${sampleTrack.id})") { api.lyricsFor(sampleTrack) }
                check("trackCredits(${sampleTrack.id})") { api.trackCredits(sampleTrack.id) }
                sampleTrack.albumId?.let { aid ->
                    check("album($aid)") { api.album(aid) }
                }
                sampleTrack.artistList.firstOrNull()?.id?.takeIf { it.isNotEmpty() }?.let { artId ->
                    check("artistFull($artId)") { api.artistFull(artId) }
                }
            }

            val ynison = YnisonApi(api.client)
            val ynisonRes = ynison.playing(token, deviceId)
            ynisonRes.fold(
                onSuccess = { p -> println("[OK]   ynison.playing -> entity=${p.entityType}:${p.entityId}, track=${p.trackId()}, progressMs=${p.progressMs}") },
                onFailure = { err -> println("[INFO] ynison.playing -> ${err.message}") },
            )

            println("=== Done: ${if (failures.isEmpty()) "ALL PASSED" else "${failures.size} FAILED"} ===")
            assertTrue(failures.isEmpty(), "Некоторые запросы завершились с ошибкой:\n${failures.joinToString("\n")}")
        } finally {
            api.close()
        }
    }

    private fun summarize(value: Any?): String = when (value) {
        null -> "null"
        is Unit -> "ok"
        is Collection<*> -> "size=${value.size}"
        is Pair<*, *> -> "(${summarize(value.first)}, ${summarize(value.second)})"
        else -> value.toString().take(120)
    }
}
