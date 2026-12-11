package com.yawave.app.network

import com.yawave.app.network.JsonParsers.asArr
import com.yawave.app.network.JsonParsers.asLong
import com.yawave.app.network.JsonParsers.asObj
import com.yawave.app.network.JsonParsers.asStr
import com.yawave.app.network.JsonParsers.hexColor
import com.yawave.app.network.JsonParsers.parseAlbum
import com.yawave.app.network.JsonParsers.parseArtist
import com.yawave.app.network.JsonParsers.parsePlaylist
import com.yawave.app.network.JsonParsers.parseTrack
import com.yawave.app.network.JsonParsers.pointer
import com.yawave.app.network.JsonParsers.strOf
import com.yawave.app.network.model.HistoryDay
import com.yawave.app.network.model.HistoryGroup
import com.yawave.app.network.model.HistoryKind
import com.yawave.app.network.model.LBlock
import com.yawave.app.network.model.Skeleton
import com.yawave.app.network.model.WAVE
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Landing page and listening history endpoints.
 */

/** Load a landing skeleton and its tab metadata. */
suspend fun YaMusicApi.landingSkeleton(id: String): Result<Skeleton> = runSuspendCatching {
    val v = getRaw("/landing/skeleton/$id?showWizard=false")
    val tabsUri = v.asObj()?.get("blocks").asArr().orEmpty()
        .firstNotNullOfOrNull { b -> b.pointer("/data/source/uri").asStr()?.takeIf { it.endsWith("/tabs") } }
    val tabs = tabsUri?.let { u -> runSuspendCatching { getRaw(u) }.getOrNull() }
    LandingParser.parseSkeleton(v, tabs)
}

/** Load an individual landing block by its source URI. */
suspend fun YaMusicApi.landingBlock(kind: String, uri: String): Result<LBlock> = runSuspendCatching {
    LandingParser.parseBlock(kind, getRaw(uri))
}

/** Load the full entity list for a landing block. */
suspend fun YaMusicApi.landingBlockEntities(kind: String, id: String): Result<LBlock> = runSuspendCatching {
    LandingParser.parseBlock(kind, getRaw("/landing/block/$id/entities?page=0&pageSize=100"))
}

private const val HISTORY_MAX_TRACKS = 1000

/** Load user listening history grouped by day. */
suspend fun YaMusicApi.history(): Result<List<HistoryDay>> = runSuspendCatching {
    val raw = getRaw("/music-history?fullModelsCount=50")
    val trimmed = trimHistory(raw)
    val filled = fillHistory(this, trimmed)
    parseHistory(filled)
}

internal fun trimHistory(v: JsonElement): JsonElement {
    val root = v.asObj() ?: return v
    val tabs = root["historyTabs"].asArr() ?: return v
    var left = HISTORY_MAX_TRACKS
    val newTabs = tabs.map { tab ->
        val tabObj = tab.asObj() ?: return@map tab
        val items = tabObj["items"].asArr() ?: return@map tab
        val newItems = items.map { it ->
            val itObj = it.asObj() ?: return@map it
            val tracks = itObj["tracks"].asArr() ?: return@map it
            val kept = tracks.take(left)
            left -= kept.size
            JsonObject(itObj.toMutableMap().apply { put("tracks", JsonArray(kept)) })
        }
        JsonObject(tabObj.toMutableMap().apply { put("items", JsonArray(newItems)) })
    }
    return JsonObject(root.toMutableMap().apply { put("historyTabs", JsonArray(newTabs)) })
}

private fun historyKey(it: JsonElement): String =
    "${strOf(it, "type")}${it.pointer("/data/itemId")?.toString() ?: ""}"

private suspend fun fillHistory(api: YaMusicApi, v: JsonElement): JsonElement {
    val seen = mutableSetOf<String>()
    val want = mutableListOf<JsonElement>()

    fun collectMissing(it: JsonElement) {
        if (it.pointer("/data/fullModel") == null && seen.add(historyKey(it))) {
            want.add(
                buildJsonObject {
                    it.asObj()?.get("type")?.let { t -> put("type", t) }
                    put(
                        "data",
                        buildJsonObject {
                            it.pointer("/data/itemId")?.let { id -> put("itemId", id) }
                        },
                    )
                },
            )
        }
    }

    for (tab in v.asObj()?.get("historyTabs").asArr().orEmpty()) {
        for (it in tab.asObj()?.get("items").asArr().orEmpty()) {
            it.asObj()?.get("context")?.let(::collectMissing)
            for (t in it.asObj()?.get("tracks").asArr().orEmpty()) {
                collectMissing(t)
            }
        }
    }

    val got = mutableMapOf<String, JsonElement>()
    for (chunk in want.chunked(200)) {
        val resp = runSuspendCatching {
            api.postRaw("/music-history/items", buildJsonObject { put("items", JsonArray(chunk)) })
        }.getOrNull() ?: break
        for (it in resp.asObj()?.get("items").asArr().orEmpty()) {
            val fm = it.pointer("/data/fullModel") ?: continue
            got[historyKey(it)] = fm
        }
    }

    if (got.isEmpty()) return v

    fun attach(it: JsonElement): JsonElement {
        if (it.pointer("/data/fullModel") != null) return it
        val fm = got[historyKey(it)] ?: return it
        val itObj = it.asObj() ?: return it
        val dataObj = itObj["data"].asObj() ?: return it
        val newData = JsonObject(dataObj.toMutableMap().apply { put("fullModel", fm) })
        return JsonObject(itObj.toMutableMap().apply { put("data", newData) })
    }

    val root = v.asObj() ?: return v
    val newTabs = root["historyTabs"].asArr().orEmpty().map { tab ->
        val tabObj = tab.asObj() ?: return@map tab
        val newItems = tabObj["items"].asArr().orEmpty().map { it ->
            val itObj = it.asObj() ?: return@map it
            val m = itObj.toMutableMap()
            itObj["context"]?.let { c -> m["context"] = attach(c) }
            itObj["tracks"].asArr()?.let { ts -> m["tracks"] = JsonArray(ts.map(::attach)) }
            JsonObject(m)
        }
        JsonObject(tabObj.toMutableMap().apply { put("items", JsonArray(newItems)) })
    }
    return JsonObject(root.toMutableMap().apply { put("historyTabs", JsonArray(newTabs)) })
}

internal fun parseHistory(v: JsonElement): List<HistoryDay> =
    v.asObj()?.get("historyTabs").asArr().orEmpty().map { tab ->
        HistoryDay(
            date = strOf(tab, "date"),
            groups = tab.asObj()?.get("items").asArr().orEmpty()
                .map(::parseHistoryGroup)
                .filter { it.tracks.isNotEmpty() },
        )
    }.filter { it.groups.isNotEmpty() }

private fun parseHistoryGroup(it: JsonElement): HistoryGroup {
    val c = it.asObj()?.get("context") ?: JsonNull
    val fm = c.pointer("/data/fullModel") ?: JsonNull
    val tracks = it.asObj()?.get("tracks").asArr().orEmpty().mapNotNull { t ->
        t.pointer("/data/fullModel")?.let(::parseTrack)
    }
    return when (strOf(c, "type")) {
        "wave" -> {
            val w = fm.asObj()?.get("wave") ?: JsonNull
            HistoryGroup(
                kind = HistoryKind.Wave,
                target = c.pointer("/data/itemId/seeds/0").asStr() ?: WAVE,
                title = strOf(w, "title").ifEmpty { "Моя волна" },
                subtitle = strOf(w, "header").ifEmpty { "Моя волна" },
                cover = fm.asObj()?.get("simpleWaveForegroundImageUrl").asStr(),
                bg = hexColor(fm.asObj()?.get("simpleWaveBackgroundColor")),
                tracks = tracks,
            )
        }
        "album" -> {
            val a = fm.asObj()?.get("album")?.let(::parseAlbum)
            if (a != null) {
                HistoryGroup(
                    kind = HistoryKind.Album,
                    target = ApiTarget.album(a.id),
                    title = a.title,
                    subtitle = fm.asObj()?.get("artists").asArr().orEmpty().map { strOf(it, "name") }.joinToString(", "),
                    cover = a.cover,
                    tracks = tracks,
                )
            } else {
                HistoryGroup(tracks = tracks)
            }
        }
        "playlist" -> {
            val p = fm.asObj()?.get("playlist")?.let(::parsePlaylist)
            if (p != null) {
                HistoryGroup(
                    kind = HistoryKind.Playlist,
                    target = ApiTarget.playlist(p.uid, p.kind),
                    title = p.title,
                    subtitle = fm.asObj()?.get("tracksCount").asLong()?.let(Fmt::tracksWord) ?: "",
                    cover = p.covers.firstOrNull(),
                    tracks = tracks,
                )
            } else {
                HistoryGroup(tracks = tracks)
            }
        }
        "artist" -> {
            val a = fm.asObj()?.get("artist")?.let(::parseArtist)
            if (a != null) {
                HistoryGroup(
                    kind = HistoryKind.Artist,
                    target = ApiTarget.artist(a.id),
                    title = a.name,
                    cover = a.cover,
                    tracks = tracks,
                )
            } else {
                HistoryGroup(tracks = tracks)
            }
        }
        else -> HistoryGroup(tracks = tracks)
    }
}
