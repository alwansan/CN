package com.nuvio.app.features.details.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.unit.Dp
import com.nuvio.app.features.details.CinemanaEpisodeMotion
import com.nuvio.app.features.details.CinemanaEpisodeMotionStyle
import com.nuvio.app.features.details.EpisodePreviewWindow
import com.nuvio.app.features.details.MetaVideo
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** One viewport and one position for the entire strip. An episode keeps its identity across moves. */
@Composable
internal fun AnimatedEpisodePreview(
    episodes: List<MetaVideo>,
    window: EpisodePreviewWindow,
    motion: CinemanaEpisodeMotion,
    spacing: Dp,
    content: @Composable (episode: MetaVideo, isCurrent: Boolean) -> Unit,
) {
    val size = window.episodes.size
    if (size == 0) return
    if (motion.style == CinemanaEpisodeMotionStyle.Off) {
        Column(verticalArrangement = Arrangement.spacedBy(spacing)) {
            window.episodes.forEach { episode -> key(episode.id) { content(episode, true) } }
        }
        return
    }

    val maxStart = episodes.size - size
    val position = remember(size) { Animatable(window.firstIndex.toFloat()) }
    val opacity = remember(size) { Animatable(1f) }
    val target = window.firstIndex.toFloat()
    val duration = motion.speed.durationMillis
    LaunchedEffect(target, maxStart, motion.style, duration) {
        val start = position.value.coerceIn(0f, maxStart.toFloat())
        if (start != position.value) position.snapTo(start)
        if (start != target) {
            if (motion.style == CinemanaEpisodeMotionStyle.Slide && abs(start - target) <= size - 1 &&
                opacity.value == 1f
            ) {
                // Retarget the live position if the user taps again before the previous move ends.
                position.animateTo(target, tween(duration, easing = FastOutSlowInEasing))
            } else {
                // Swap an unrelated window while invisible instead of drawing two windows over each other.
                opacity.animateTo(0f, tween(duration / 3))
                position.snapTo(target)
            }
        }
        if (opacity.value != 1f) opacity.animateTo(1f, tween(duration * 2 / 3))
    }
    val coverage by remember(position, size, maxStart) {
        derivedStateOf {
            val start = position.value.coerceIn(0f, maxStart.toFloat())
            (floor(start).toInt() - 1).coerceAtLeast(0) until
                (ceil(start).toInt() + size + 1).coerceAtMost(maxStart + size)
        }
    }
    // Capture the measured rows' indices, even if a new animation frame arrives before placement.
    val indexes = coverage
    val active = window.firstIndex until (window.firstIndex + size)
    Layout(
        modifier = Modifier.fillMaxWidth().clipToBounds().graphicsLayer { alpha = opacity.value },
        content = {
            for (index in indexes) {
                val episode = episodes[index]
                key(episode.id) {
                    val current = index in active
                    Box(if (current) Modifier else Modifier.clearAndSetSemantics { hideFromAccessibility() }) {
                        content(episode, current)
                    }
                }
            }
        },
    ) { measurables, constraints ->
        val rows = measurables.map { it.measure(constraints.copy(minHeight = 0)) }
        val rowHeight = rows.maxOf { it.height }
        val gap = spacing.roundToPx()
        val stride = rowHeight + gap
        val height = stride * size - gap
        layout(rows.maxOf { it.width }, height) {
            val offset = (position.value.coerceIn(0f, maxStart.toFloat()) * stride).roundToInt()
            rows.forEachIndexed { slot, row ->
                val top = (indexes.first + slot) * stride - offset
                val visibleHeight = (minOf(top + row.height, height) - maxOf(top, 0)).coerceAtLeast(0)
                row.placeRelativeWithLayer(0, top) {
                    alpha = if (row.height == 0) 1f else (visibleHeight / (row.height * 0.55f)).coerceIn(0f, 1f)
                }
            }
        }
    }
}
