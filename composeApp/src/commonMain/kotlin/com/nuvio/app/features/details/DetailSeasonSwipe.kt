package com.nuvio.app.features.details

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs

internal fun seasonAfterSwipe(
    seasons: List<Int>,
    currentSeason: Int,
    displacement: Float,
    threshold: Float,
    rtl: Boolean,
): Int? {
    val index = seasons.indexOf(currentSeason)
    if (index < 0 || abs(displacement) < threshold) return null
    val next = if (rtl) displacement > 0 else displacement < 0
    return seasons.getOrNull(index + if (next) 1 else -1)
}

@Composable
internal fun seasonSwipeModifier(
    seasons: List<Int>,
    season: Int,
    onSelect: (Int) -> Unit,
): Modifier {
    if (seasons.size < 2) return Modifier
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val select by rememberUpdatedState(onSelect)
    return Modifier.pointerInput(seasons, season, rtl) {
        var displacement = 0f
        detectHorizontalDragGestures(
            onDragStart = { displacement = 0f },
            onDragEnd = {
                val threshold = (size.width * 0.14f).coerceIn(38.dp.toPx(), 76.dp.toPx())
                seasonAfterSwipe(seasons, season, displacement, threshold, rtl)?.let(select)
            },
            onHorizontalDrag = { _, delta -> displacement += delta },
        )
    }
}

internal fun seasonSlideDirection(seasons: List<Int>, from: Int, to: Int, rtl: Boolean): Int {
    val forward = seasons.indexOf(to) > seasons.indexOf(from)
    return if (forward != rtl) 1 else -1
}

internal fun seasonSlide(direction: Int): ContentTransform =
    (slideInHorizontally(tween(310)) { direction * (it * 4 / 5) } + fadeIn(tween(245)))
        .togetherWith(slideOutHorizontally(tween(280)) { -direction * (it * 4 / 5) } + fadeOut(tween(200)))
