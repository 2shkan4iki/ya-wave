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
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.NavDirection

@Composable
internal fun AppRouteTransition(
    targetRoute: AppRoute,
    direction: NavDirection,
    skipAnimation: Boolean,
    content: @Composable (AppRoute) -> Unit,
) {
    AnimatedContent(
        targetState = targetRoute,
        transitionSpec = {
            if (skipAnimation) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                when (direction) {
                    NavDirection.Back ->
                        (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                            slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { -it / 10 })
                            .togetherWith(
                                fadeOut(tween(140, easing = FastOutSlowInEasing)) +
                                    slideOutHorizontally(tween(140, easing = FastOutSlowInEasing)) { it / 14 },
                            )
                    NavDirection.Forward ->
                        (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                            slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { it / 10 })
                            .togetherWith(
                                fadeOut(tween(140, easing = FastOutSlowInEasing)) +
                                    slideOutHorizontally(tween(140, easing = FastOutSlowInEasing)) { -it / 14 },
                            )
                    NavDirection.Tab ->
                        (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                            slideInVertically(tween(220, easing = FastOutSlowInEasing)) { 12 })
                            .togetherWith(fadeOut(tween(110, easing = FastOutSlowInEasing)))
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
