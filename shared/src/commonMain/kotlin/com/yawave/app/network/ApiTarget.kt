package com.yawave.app.network

/**
 * Target keys for pages, cards, and pins: `album:ID`, `artist:ID`, `playlist:UID:KIND`.
 */
object ApiTarget {
    fun album(id: Any): String = "album:$id"
    fun artist(id: Any): String = "artist:$id"
    fun playlist(uid: Any, kind: Any): String = "playlist:$uid:$kind"

    /** Convert a playlist target into a rotor seed. */
    fun playlistWaveSeed(target: String): String {
        val t = target.trim()
        if (t == "likes") return "user:onyourwave"
        if (t.startsWith("playlist:")) {
            val parts = t.removePrefix("playlist:").split(':')
            if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                if (parts[1] == "3") return "user:onyourwave"
                return "playlist:${parts[0]}_${parts[1]}"
            }
            return "playlist:${t.removePrefix("playlist:")}"
        }
        return t
    }
}
