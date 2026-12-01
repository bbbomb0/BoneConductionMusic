package com.k80uu.miuixhapticsreference

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds

/** App-owned transition, not a private HyperOS API. No size animation for a full-page host. */
@Composable
internal fun DirectionalPageHost(
    page: Int,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable (Int) -> Unit,
) {
    AnimatedContent(page, modifier.clipToBounds(), transitionSpec = {
        if (reducedMotion) {
            (EnterTransition.None togetherWith ExitTransition.None).using(null)
        } else {
            val direction = if (targetState > initialState) 1 else -1
            ((slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { direction * it / 10 } +
                fadeIn(tween(170)) + scaleIn(tween(260), initialScale = 0.985f)) togetherWith
                (slideOutHorizontally(tween(210, easing = FastOutSlowInEasing)) { -direction * it / 14 } +
                    fadeOut(tween(110)) + scaleOut(tween(210), targetScale = 0.99f))).using(null)
        }
    }, label = "directional-pages") { content(it) }
}
