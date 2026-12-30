package com.yawave.app.ui.shell

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.NavDirection

internal fun desktopTopLevelSectionIndex(route: AppRoute): Int? = when (route) {
    AppRoute.Search -> 0
    AppRoute.Wave -> 1
    AppRoute.Trends -> 2
    AppRoute.Concerts -> 3
    AppRoute.NonMusic -> 4
    AppRoute.Collection -> 5
    else -> null
}

/**
 * Returns +1 when switching downward (previous section is above target, e.g. Wave -> Trends),
 * -1 when switching upward (previous section is below target, e.g. Trends -> Wave),
 * or 0 when either route is not a top-level section or routes are equal.
 */
internal fun resolveDesktopTabSlideDirection(from: AppRoute, to: AppRoute): Int {
    val fromIdx = desktopTopLevelSectionIndex(from) ?: return 0
    val toIdx = desktopTopLevelSectionIndex(to) ?: return 0
    return when {
        toIdx > fromIdx -> 1
        toIdx < fromIdx -> -1
        else -> 0
    }
}

@Composable
internal fun AppRouteTransition(
    targetRoute: AppRoute,
    direction: NavDirection,
    skipAnimation: Boolean,
    narrow: Boolean = false,
    content: @Composable (AppRoute) -> Unit,
) {
    AnimatedContent(
        targetState = targetRoute,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            if (skipAnimation) {
                (EnterTransition.None togetherWith ExitTransition.None).using(null)
            } else {
                when (direction) {
                    NavDirection.Back ->
                        (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                            slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { -it / 10 })
                            .togetherWith(
                                fadeOut(tween(140, easing = FastOutSlowInEasing)) +
                                    slideOutHorizontally(tween(140, easing = FastOutSlowInEasing)) { it / 14 },
                            )
                            .using(null)
                    NavDirection.Forward ->
                        (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                            slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { it / 10 })
                            .togetherWith(
                                fadeOut(tween(140, easing = FastOutSlowInEasing)) +
                                    slideOutHorizontally(tween(140, easing = FastOutSlowInEasing)) { -it / 14 },
                            )
                            .using(null)
                    NavDirection.Tab ->
                        if (narrow) {
                            (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                                slideInVertically(tween(220, easing = FastOutSlowInEasing)) { 12 })
                                .togetherWith(fadeOut(tween(110, easing = FastOutSlowInEasing)))
                                .using(null)
                        } else {
                            when (resolveDesktopTabSlideDirection(initialState, targetState)) {
                                1 ->
                                    (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                                        slideInVertically(tween(260, easing = FastOutSlowInEasing)) {
                                            (it * 0.28f).toInt().coerceAtLeast(32)
                                        })
                                        .togetherWith(
                                            fadeOut(tween(150, easing = FastOutSlowInEasing)) +
                                                slideOutVertically(tween(220, easing = FastOutSlowInEasing)) {
                                                    -(it * 0.22f).toInt().coerceAtLeast(24)
                                                },
                                        )
                                        .using(null)
                                -1 ->
                                    (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                                        slideInVertically(tween(260, easing = FastOutSlowInEasing)) {
                                            -(it * 0.28f).toInt().coerceAtLeast(32)
                                        })
                                        .togetherWith(
                                            fadeOut(tween(150, easing = FastOutSlowInEasing)) +
                                                slideOutVertically(tween(220, easing = FastOutSlowInEasing)) {
                                                    (it * 0.22f).toInt().coerceAtLeast(24)
                                                },
                                        )
                                        .using(null)
                                else ->
                                    fadeIn(tween(220, easing = FastOutSlowInEasing))
                                        .togetherWith(fadeOut(tween(140, easing = FastOutSlowInEasing)))
                                        .using(null)
                            }
                        }
                }
            }
        },
        label = "routeTransition",
    ) { route ->
        // AnimatedContent can retain the outgoing route for a frame even with no exit
        // transition. A completed swipe must reveal only its destination immediately.
        if (!skipAnimation || route == targetRoute) {
            content(route)
        }
    }
}
