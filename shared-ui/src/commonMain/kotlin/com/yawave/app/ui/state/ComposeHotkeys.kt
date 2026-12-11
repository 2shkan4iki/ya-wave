package com.yawave.app.ui.state

import androidx.compose.ui.input.key.Key

private val composeKeyToName: Map<Key, String> = mapOf(
    Key.A to "KeyA",
    Key.B to "KeyB",
    Key.C to "KeyC",
    Key.D to "KeyD",
    Key.E to "KeyE",
    Key.F to "KeyF",
    Key.G to "KeyG",
    Key.H to "KeyH",
    Key.I to "KeyI",
    Key.J to "KeyJ",
    Key.K to "KeyK",
    Key.L to "KeyL",
    Key.M to "KeyM",
    Key.N to "KeyN",
    Key.O to "KeyO",
    Key.P to "KeyP",
    Key.Q to "KeyQ",
    Key.R to "KeyR",
    Key.S to "KeyS",
    Key.T to "KeyT",
    Key.U to "KeyU",
    Key.V to "KeyV",
    Key.W to "KeyW",
    Key.X to "KeyX",
    Key.Y to "KeyY",
    Key.Z to "KeyZ",
    Key.Zero to "Digit0",
    Key.One to "Digit1",
    Key.Two to "Digit2",
    Key.Three to "Digit3",
    Key.Four to "Digit4",
    Key.Five to "Digit5",
    Key.Six to "Digit6",
    Key.Seven to "Digit7",
    Key.Eight to "Digit8",
    Key.Nine to "Digit9",
    Key.DirectionUp to "ArrowUp",
    Key.DirectionDown to "ArrowDown",
    Key.DirectionLeft to "ArrowLeft",
    Key.DirectionRight to "ArrowRight",
    Key.Spacebar to "Space",
    Key.Comma to "Comma",
    Key.Period to "Period",
    Key.Slash to "Slash",
    Key.Semicolon to "Semicolon",
    Key.Apostrophe to "Quote",
    Key.LeftBracket to "BracketLeft",
    Key.RightBracket to "BracketRight",
    Key.Minus to "Minus",
    Key.Equals to "Equal",
    Key.Grave to "Backquote",
    Key.Backslash to "Backslash",
    Key.Insert to "Insert",
    Key.Delete to "Delete",
    Key.MoveHome to "Home",
    Key.MoveEnd to "End",
    Key.PageUp to "PageUp",
    Key.PageDown to "PageDown",
    Key.F1 to "F1",
    Key.F2 to "F2",
    Key.F3 to "F3",
    Key.F4 to "F4",
    Key.F5 to "F5",
    Key.F6 to "F6",
    Key.F7 to "F7",
    Key.F8 to "F8",
    Key.F9 to "F9",
    Key.F10 to "F10",
    Key.F11 to "F11",
    Key.F12 to "F12",
    Key.NumPad0 to "Numpad0",
    Key.NumPad1 to "Numpad1",
    Key.NumPad2 to "Numpad2",
    Key.NumPad3 to "Numpad3",
    Key.NumPad4 to "Numpad4",
    Key.NumPad5 to "Numpad5",
    Key.NumPad6 to "Numpad6",
    Key.NumPad7 to "Numpad7",
    Key.NumPad8 to "Numpad8",
    Key.NumPad9 to "Numpad9",
    Key.NumPadAdd to "NumpadAdd",
    Key.NumPadSubtract to "NumpadSubtract",
    Key.NumPadMultiply to "NumpadMultiply",
    Key.NumPadDivide to "NumpadDivide",
    Key.NumPadDot to "NumpadDecimal",
)

fun HotkeyKeyCatalog.nameForKey(key: Key): String? = composeKeyToName[key]

fun findHotkeyActionForKey(
    bindings: Map<HotkeyAction, List<String?>>,
    key: Key,
): HotkeyAction? = findHotkeyActionForKeyName(bindings, HotkeyKeyCatalog.nameForKey(key))

fun findSystemMediaActionForKey(key: Key): SystemMediaAction? = when (key) {
    Key.MediaPlayPause, Key.HeadsetHook -> SystemMediaAction.PlayPause
    Key.MediaPlay -> SystemMediaAction.Play
    Key.MediaPause -> SystemMediaAction.Pause
    Key.MediaStop -> SystemMediaAction.Stop
    Key.MediaNext -> SystemMediaAction.NextTrack
    Key.MediaPrevious -> SystemMediaAction.PrevTrack
    else -> null
}
