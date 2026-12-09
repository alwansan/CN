package com.nuvio.app.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal const val DefaultFastScrollbarOpacity = 20

@Composable
internal fun NuvioFastScrollbar(
    state: LazyListState,
    modifier: Modifier = Modifier,
    opacityPercent: Int = 100,
) {
    val alpha = opacityPercent.coerceIn(0, 100) / 100f
    if (alpha == 0f || (!state.canScrollBackward && !state.canScrollForward)) return
    val track = MaterialTheme.colorScheme.outlineVariant.copy(alpha = alpha)
    val thumb = MaterialTheme.colorScheme.primary.copy(alpha = alpha)
    var draggedFraction by remember(state) { mutableFloatStateOf(Float.NaN) }
    Canvas(
        modifier.fillMaxHeight().width(24.dp)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(state.fastScrollFraction(), 0f..1f)
                setProgress { state.seekFastScroll(it); true }
            }
            .pointerInput(state) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val thumbHeight = state.thumbHeight(size.height.toFloat(), 34.dp.toPx())
                    val travel = (size.height - thumbHeight).coerceAtLeast(1f)
                    val thumbTop = travel * state.fastScrollFraction()
                    val grab = if (down.position.y in thumbTop..(thumbTop + thumbHeight)) {
                        down.position.y - thumbTop
                    } else {
                        thumbHeight / 2f
                    }
                    fun move(y: Float) {
                        draggedFraction = ((y - grab) / travel).coerceIn(0f, 1f)
                        state.seekFastScroll(draggedFraction)
                    }
                    down.consume()
                    try {
                        move(down.position.y)
                        while (true) {
                            val pointer = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!pointer.pressed) break
                            pointer.consume()
                            move(pointer.position.y)
                        }
                    } finally {
                        draggedFraction = Float.NaN
                    }
                }
            },
    ) {
        val thumbHeight = state.thumbHeight(size.height, 34.dp.toPx())
        val fraction = if (draggedFraction.isNaN()) state.fastScrollFraction() else draggedFraction
        val width = 4.dp.toPx()
        val x = (size.width - width) / 2f
        val corners = CornerRadius(width / 2f)
        val top = (size.height - thumbHeight) * fraction
        drawRoundRect(track, Offset(x, 0f), Size(width, top), corners)
        val bottom = top + thumbHeight
        drawRoundRect(track, Offset(x, bottom), Size(width, size.height - bottom), corners)
        drawRoundRect(thumb, Offset(x, top), Size(width, thumbHeight), corners)
    }
}

private fun LazyListState.visibleScrollableItems(): Int =
    layoutInfo.visibleItemsInfo.count { it.index >= firstVisibleItemIndex }.coerceAtLeast(1)

private fun LazyListState.thumbHeight(height: Float, minimum: Float): Float {
    val total = layoutInfo.totalItemsCount.coerceAtLeast(1)
    return (height * visibleScrollableItems() / total).coerceIn(minimum.coerceAtMost(height), height)
}

private fun LazyListState.fastScrollFraction(): Float {
    if (!canScrollBackward) return 0f
    if (!canScrollForward) return 1f
    val firstSize = layoutInfo.visibleItemsInfo.firstOrNull { it.index == firstVisibleItemIndex }?.size ?: 1
    val first = firstVisibleItemIndex + firstVisibleItemScrollOffset.toFloat() / firstSize.coerceAtLeast(1)
    val range = (layoutInfo.totalItemsCount - visibleScrollableItems()).coerceAtLeast(1)
    return (first / range).coerceIn(0f, 1f)
}

private fun LazyListState.seekFastScroll(fraction: Float) {
    val total = layoutInfo.totalItemsCount
    if (total == 0) return
    val lastStart = (total - visibleScrollableItems()).coerceAtLeast(1)
    val index = if (fraction >= 1f) total - 1 else (fraction.coerceAtLeast(0f) * lastStart).roundToInt()
    requestScrollToItem(index.coerceIn(0, total - 1))
}
