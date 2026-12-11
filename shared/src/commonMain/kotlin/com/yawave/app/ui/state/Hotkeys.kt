package com.yawave.app.ui.state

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
        val name: String,
        val label: String,
    )

    val entries: List<Entry> = listOf(
        Entry("KeyA", "A"),
        Entry("KeyB", "B"),
        Entry("KeyC", "C"),
        Entry("KeyD", "D"),
        Entry("KeyE", "E"),
        Entry("KeyF", "F"),
        Entry("KeyG", "G"),
        Entry("KeyH", "H"),
        Entry("KeyI", "I"),
        Entry("KeyJ", "J"),
        Entry("KeyK", "K"),
        Entry("KeyL", "L"),
        Entry("KeyM", "M"),
        Entry("KeyN", "N"),
        Entry("KeyO", "O"),
        Entry("KeyP", "P"),
        Entry("KeyQ", "Q"),
        Entry("KeyR", "R"),
        Entry("KeyS", "S"),
        Entry("KeyT", "T"),
        Entry("KeyU", "U"),
        Entry("KeyV", "V"),
        Entry("KeyW", "W"),
        Entry("KeyX", "X"),
        Entry("KeyY", "Y"),
        Entry("KeyZ", "Z"),
        Entry("Digit0", "0"),
        Entry("Digit1", "1"),
        Entry("Digit2", "2"),
        Entry("Digit3", "3"),
        Entry("Digit4", "4"),
        Entry("Digit5", "5"),
        Entry("Digit6", "6"),
        Entry("Digit7", "7"),
        Entry("Digit8", "8"),
        Entry("Digit9", "9"),
        Entry("ArrowUp", "↑"),
        Entry("ArrowDown", "↓"),
        Entry("ArrowLeft", "←"),
        Entry("ArrowRight", "→"),
        Entry("Space", "Пробел"),
        Entry("Comma", ","),
        Entry("Period", "."),
        Entry("Slash", "/"),
        Entry("Semicolon", ";"),
        Entry("Quote", "'"),
        Entry("BracketLeft", "["),
        Entry("BracketRight", "]"),
        Entry("Minus", "-"),
        Entry("Equal", "="),
        Entry("Backquote", "`"),
        Entry("Backslash", "\\"),
        Entry("Insert", "Insert"),
        Entry("Delete", "Delete"),
        Entry("Home", "Home"),
        Entry("End", "End"),
        Entry("PageUp", "PgUp"),
        Entry("PageDown", "PgDn"),
        Entry("F1", "F1"),
        Entry("F2", "F2"),
        Entry("F3", "F3"),
        Entry("F4", "F4"),
        Entry("F5", "F5"),
        Entry("F6", "F6"),
        Entry("F7", "F7"),
        Entry("F8", "F8"),
        Entry("F9", "F9"),
        Entry("F10", "F10"),
        Entry("F11", "F11"),
        Entry("F12", "F12"),
        Entry("Numpad0", "Num 0"),
        Entry("Numpad1", "Num 1"),
        Entry("Numpad2", "Num 2"),
        Entry("Numpad3", "Num 3"),
        Entry("Numpad4", "Num 4"),
        Entry("Numpad5", "Num 5"),
        Entry("Numpad6", "Num 6"),
        Entry("Numpad7", "Num 7"),
        Entry("Numpad8", "Num 8"),
        Entry("Numpad9", "Num 9"),
        Entry("NumpadAdd", "Num +"),
        Entry("NumpadSubtract", "Num -"),
        Entry("NumpadMultiply", "Num *"),
        Entry("NumpadDivide", "Num /"),
        Entry("NumpadDecimal", "Num ."),
    )

    private val byName: Map<String, Entry> = entries.associateBy { it.name }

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

fun findHotkeyActionForKeyName(
    bindings: Map<HotkeyAction, List<String?>>,
    keyName: String?,
): HotkeyAction? {
    if (keyName.isNullOrBlank()) return null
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
