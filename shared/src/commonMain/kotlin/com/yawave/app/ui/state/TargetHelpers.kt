package com.yawave.app.ui.state

import com.yawave.app.network.model.Pin

fun isLikesTarget(target: String, playlistKind: String? = null): Boolean {
    if (target == "likes" || playlistKind == "3") return true
    if (!target.startsWith("playlist:")) return false
    val parts = target.removePrefix("playlist:").split(':')
    return parts.size == 2 && parts[0].isNotEmpty() && parts[1] == "3"
}

fun isTargetPinned(pins: List<Pin>, target: String): Boolean =
    if (isLikesTarget(target)) {
        pins.any { it.target == target || isLikesTarget(it.target) }
    } else {
        pins.any { it.target == target }
    }
