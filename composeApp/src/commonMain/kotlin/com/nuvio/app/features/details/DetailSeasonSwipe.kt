package com.nuvio.app.features.details

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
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

@Composable
internal fun rememberVerticalSeasonOffset(
    metaId: String,
    seasons: List<Int>,
    currentSeason: Int?,
): State<Float> {
    val offset = remember(metaId) { Animatable(0f) }
    var previousSeason by remember(metaId) { mutableStateOf<Int?>(null) }
    val distance = with(LocalDensity.current) { 26.dp.toPx() }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    LaunchedEffect(currentSeason, seasons, rtl) {
        val from = previousSeason?.let(seasons::indexOf) ?: -1
        val to = currentSeason?.let(seasons::indexOf) ?: -1
        previousSeason = currentSeason
        if (from < 0 || to < 0 || from == to) return@LaunchedEffect
        val next = to > from
        offset.snapTo(if (next == rtl) -distance else distance)
        offset.animateTo(0f, tween(200))
    }
    return offset.asState()
}
