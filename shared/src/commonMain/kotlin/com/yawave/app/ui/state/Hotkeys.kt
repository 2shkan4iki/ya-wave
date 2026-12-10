package com.yawave.app.ui.state

import androidx.compose.ui.input.key.Key

enum class HotkeyAction(
    val id: String,
    val title: String,
    val defaultKeys: List<String>,
) {
    TogglePlay("play", "Пауза и воспроизведение", listOf("Space")),
    NextTrack("next", "Следующий трек", listOf("KeyN")),
    PrevTrack("prev", "Предыдущий трек", listOf("KeyP")),
    SeekForward("forward", "Перемотать вперёд на 5 с", listOf("ArrowRight")),
    SeekBackward("backward", "Перемотать назад на 5 с", listOf("ArrowLeft")),
    VolumeUp("volume_up", "Прибавить громкость", listOf("ArrowUp")),
    VolumeDown("volume_down", "Убавить громкость", listOf("ArrowDown")),
    ToggleShuffle("shuffle", "Перемешать", listOf("KeyS")),
    CycleRepeat("repeat", "Режим повтора", listOf("KeyR")),
    ToggleLike("like", "Мне нравится", listOf("KeyL")),
    ToggleMute("mute", "Выключить звук", listOf("KeyM")),
    ToggleFullscreen("fullscreen", "Полноэкранный плеер", listOf("KeyF")),
}

object HotkeyKeyCatalog {
    data class Entry(
        val key: Key,
        val name: String,
        val label: String,
    )

    val entries: List<Entry> = listOf(
        Entry(Key.A, "KeyA", "A"),
        Entry(Key.B, "KeyB", "B"),
        Entry(Key.C, "KeyC", "C"),
        Entry(Key.D, "KeyD", "D"),
        Entry(Key.E, "KeyE", "E"),
        Entry(Key.F, "KeyF", "F"),
        Entry(Key.G, "KeyG", "G"),
        Entry(Key.H, "KeyH", "H"),
        Entry(Key.I, "KeyI", "I"),
        Entry(Key.J, "KeyJ", "J"),
        Entry(Key.K, "KeyK", "K"),
        Entry(Key.L, "KeyL", "L"),
        Entry(Key.M, "KeyM", "M"),
        Entry(Key.N, "KeyN", "N"),
        Entry(Key.O, "KeyO", "O"),
        Entry(Key.P, "KeyP", "P"),
        Entry(Key.Q, "KeyQ", "Q"),
        Entry(Key.R, "KeyR", "R"),
        Entry(Key.S, "KeyS", "S"),
        Entry(Key.T, "KeyT", "T"),
        Entry(Key.U, "KeyU", "U"),
        Entry(Key.V, "KeyV", "V"),
        Entry(Key.W, "KeyW", "W"),
        Entry(Key.X, "KeyX", "X"),
        Entry(Key.Y, "KeyY", "Y"),
        Entry(Key.Z, "KeyZ", "Z"),
        Entry(Key.Zero, "Digit0", "0"),
        Entry(Key.One, "Digit1", "1"),
        Entry(Key.Two, "Digit2", "2"),
        Entry(Key.Three, "Digit3", "3"),
        Entry(Key.Four, "Digit4", "4"),
        Entry(Key.Five, "Digit5", "5"),
        Entry(Key.Six, "Digit6", "6"),
        Entry(Key.Seven, "Digit7", "7"),
        Entry(Key.Eight, "Digit8", "8"),
        Entry(Key.Nine, "Digit9", "9"),
        Entry(Key.DirectionUp, "ArrowUp", "↑"),
        Entry(Key.DirectionDown, "ArrowDown", "↓"),
        Entry(Key.DirectionLeft, "ArrowLeft", "←"),
        Entry(Key.DirectionRight, "ArrowRight", "→"),
        Entry(Key.Spacebar, "Space", "Пробел"),
        Entry(Key.Comma, "Comma", ","),
        Entry(Key.Period, "Period", "."),
        Entry(Key.Slash, "Slash", "/"),
        Entry(Key.Semicolon, "Semicolon", ";"),
        Entry(Key.Apostrophe, "Quote", "'"),
        Entry(Key.LeftBracket, "BracketLeft", "["),
        Entry(Key.RightBracket, "BracketRight", "]"),
        Entry(Key.Minus, "Minus", "-"),
        Entry(Key.Equals, "Equal", "="),
        Entry(Key.Grave, "Backquote", "`"),
        Entry(Key.Backslash, "Backslash", "\\"),
        Entry(Key.Insert, "Insert", "Insert"),
        Entry(Key.Delete, "Delete", "Delete"),
        Entry(Key.MoveHome, "Home", "Home"),
        Entry(Key.MoveEnd, "End", "End"),
        Entry(Key.PageUp, "PageUp", "PgUp"),
        Entry(Key.PageDown, "PageDown", "PgDn"),
        Entry(Key.F1, "F1", "F1"),
        Entry(Key.F2, "F2", "F2"),
        Entry(Key.F3, "F3", "F3"),
        Entry(Key.F4, "F4", "F4"),
        Entry(Key.F5, "F5", "F5"),
        Entry(Key.F6, "F6", "F6"),
        Entry(Key.F7, "F7", "F7"),
        Entry(Key.F8, "F8", "F8"),
        Entry(Key.F9, "F9", "F9"),
        Entry(Key.F10, "F10", "F10"),
        Entry(Key.F11, "F11", "F11"),
        Entry(Key.F12, "F12", "F12"),
        Entry(Key.NumPad0, "Numpad0", "Num 0"),
        Entry(Key.NumPad1, "Numpad1", "Num 1"),
        Entry(Key.NumPad2, "Numpad2", "Num 2"),
        Entry(Key.NumPad3, "Numpad3", "Num 3"),
        Entry(Key.NumPad4, "Numpad4", "Num 4"),
        Entry(Key.NumPad5, "Numpad5", "Num 5"),
        Entry(Key.NumPad6, "Numpad6", "Num 6"),
        Entry(Key.NumPad7, "Numpad7", "Num 7"),
        Entry(Key.NumPad8, "Numpad8", "Num 8"),
        Entry(Key.NumPad9, "Numpad9", "Num 9"),
        Entry(Key.NumPadAdd, "NumpadAdd", "Num +"),
        Entry(Key.NumPadSubtract, "NumpadSubtract", "Num -"),
        Entry(Key.NumPadMultiply, "NumpadMultiply", "Num *"),
        Entry(Key.NumPadDivide, "NumpadDivide", "Num /"),
        Entry(Key.NumPadDot, "NumpadDecimal", "Num ."),
    )

    private val byKey: Map<Key, Entry> = entries.associateBy { it.key }
    private val byName: Map<String, Entry> = entries.associateBy { it.name }

    fun nameForKey(key: Key): String? = byKey[key]?.name

    fun labelForName(name: String?): String =
        if (name.isNullOrBlank()) "—" else byName[name]?.label ?: "—"

    fun isSupportedName(name: String?): Boolean =
        !name.isNullOrBlank() && name in byName
}

fun defaultHotkeyBindings(): Map<HotkeyAction, List<String?>> =
    HotkeyAction.entries.associateWith { action -> action.defaultKeys.map { it } }

fun resolveHotkeyBindings(saved: Map<String, List<String>>): Map<HotkeyAction, List<String?>> {
    if (saved.isEmpty()) return defaultHotkeyBindings()
    val result = defaultHotkeyBindings().toMutableMap()
    val claimed = mutableSetOf<String>()
    for (action in HotkeyAction.entries) {
        val raw = saved[action.id] ?: continue
        val slotCount = action.defaultKeys.size
        val resolved = MutableList<String?>(slotCount) { null }
        for (slot in 0 until minOf(slotCount, raw.size)) {
            val name = raw[slot]
            if (HotkeyKeyCatalog.isSupportedName(name) && claimed.add(name)) {
                resolved[slot] = name
            }
        }
        result[action] = resolved
    }
    // Clear any default keys that were claimed by customized actions
    for (action in HotkeyAction.entries) {
        if (action.id in saved) continue
        val updated = result[action].orEmpty().map { keyName ->
            if (keyName != null && keyName in claimed) null else keyName
        }
        result[action] = updated
    }
    return result
}

fun assignHotkeyBinding(
    current: Map<HotkeyAction, List<String?>>,
    action: HotkeyAction,
    slot: Int,
    keyName: String,
): Map<HotkeyAction, List<String?>> {
    if (!HotkeyKeyCatalog.isSupportedName(keyName)) return current
    val targetSlots = current[action] ?: action.defaultKeys.map { it }
    if (slot !in targetSlots.indices) return current
    val next = LinkedHashMap<HotkeyAction, List<String?>>(HotkeyAction.entries.size)
    for (act in HotkeyAction.entries) {
        val slots = (current[act] ?: act.defaultKeys.map { it }).map { existing ->
            if (existing == keyName) null else existing
        }.toMutableList()
        if (act == action) {
            slots[slot] = keyName
        }
        next[act] = slots
    }
    return next
}

fun serializeHotkeyBindings(bindings: Map<HotkeyAction, List<String?>>): Map<String, List<String>> {
    val defaults = defaultHotkeyBindings()
    if (bindings == defaults) return emptyMap()
    return HotkeyAction.entries.associate { action ->
        val slots = bindings[action] ?: action.defaultKeys.map { it }
        action.id to slots.map { it.orEmpty() }
    }
}

fun findHotkeyActionForKey(
    bindings: Map<HotkeyAction, List<String?>>,
    key: Key,
): HotkeyAction? {
    val keyName = HotkeyKeyCatalog.nameForKey(key) ?: return null
    return HotkeyAction.entries.firstOrNull { action ->
        bindings[action].orEmpty().any { it == keyName }
    }
}

enum class SystemMediaAction {
    PlayPause,
    Play,
    Pause,
    Stop,
    NextTrack,
    PrevTrack,
}

fun findSystemMediaActionForKey(key: Key): SystemMediaAction? = when (key) {
    Key.MediaPlayPause, Key.HeadsetHook -> SystemMediaAction.PlayPause
    Key.MediaPlay -> SystemMediaAction.Play
    Key.MediaPause -> SystemMediaAction.Pause
    Key.MediaStop -> SystemMediaAction.Stop
    Key.MediaNext -> SystemMediaAction.NextTrack
    Key.MediaPrevious -> SystemMediaAction.PrevTrack
    else -> null
}
