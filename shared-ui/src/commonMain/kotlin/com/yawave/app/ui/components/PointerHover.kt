package com.yawave.app.ui.components

import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType

/**
 * Computes the next hover state from a raw [PointerEvent].
 *
 * Touch pointers ([PointerType.Touch]) never hover: during touch scrolling on
 * Android/iOS, [PointerEventType.Move] fires on list rows and cards without a
 * matching [PointerEventType.Exit] when the scroll container intercepts or the
 * finger lifts, which otherwise leaves hover highlights stuck.
 */
internal fun nextPointerHoverState(
    currentHovered: Boolean,
    eventType: PointerEventType,
    pointerTypes: List<PointerType>,
): Boolean {
    if (pointerTypes.any { it == PointerType.Touch }) {
        return false
    }
    return when (eventType) {
        PointerEventType.Enter, PointerEventType.Move -> true
        PointerEventType.Exit -> false
        else -> currentHovered
    }
}

internal fun PointerEvent.nextHoverState(currentHovered: Boolean): Boolean =
    nextPointerHoverState(
        currentHovered = currentHovered,
        eventType = type,
        pointerTypes = changes.map { it.type },
    )
