package com.nuvio.app.features.details.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import com.nuvio.app.features.details.CinemanaEpisodeMotion
import com.nuvio.app.features.details.CinemanaEpisodeMotionStyle
import com.nuvio.app.features.details.MetaVideo
import kotlin.math.abs

private data class PreviewSlotContent(val episode: MetaVideo, val windowStart: Int)

/** The outer list keeps its slot keys. Only the cards inside the preview move. */
@Composable
internal fun AnimatedEpisodePreviewSlot(
    episode: MetaVideo,
    windowStart: Int,
    slot: Int,
    windowSize: Int,
    motion: CinemanaEpisodeMotion,
    content: @Composable (episode: MetaVideo, isCurrent: Boolean) -> Unit,
) {
    if (motion.style == CinemanaEpisodeMotionStyle.Off) {
        content(episode, true)
        return
    }
    val duration = motion.speed.durationMillis
    AnimatedContent(
        targetState = PreviewSlotContent(episode, windowStart),
        contentKey = { it.episode.id },
        modifier = Modifier.clipToBounds(),
        transitionSpec = {
            val shift = targetState.windowStart - initialState.windowStart
            val canSlide = motion.style == CinemanaEpisodeMotionStyle.Slide && abs(shift) in 1..2
            val transition = if (canSlide) {
                val direction = if (shift > 0) 1 else -1
                val oldIndex = initialState.windowStart + slot
                val newIndex = targetState.windowStart + slot
                val enteringWindow = newIndex !in initialState.windowStart until (initialState.windowStart + windowSize)
                val leavingWindow = oldIndex !in targetState.windowStart until (targetState.windowStart + windowSize)
                val enter = slideInVertically(tween(duration, easing = FastOutSlowInEasing)) { direction * it } +
                    if (enteringWindow) fadeIn(tween(duration)) else EnterTransition.None
                val exit = slideOutVertically(tween(duration, easing = FastOutSlowInEasing)) { -direction * it } +
                    if (leavingWindow) fadeOut(tween(duration)) else ExitTransition.None
                enter togetherWith exit
            } else {
                // An episode picked far away through “Show all” shouldn't fly past the preview.
                fadeIn(tween(duration)) togetherWith fadeOut(tween(duration))
            }
            transition.using(null)
        },
        label = "episode_preview_slot",
    ) { shown ->
        val isCurrent = shown.episode.id == episode.id
        Box(if (isCurrent) Modifier else Modifier.clearAndSetSemantics { hideFromAccessibility() }) {
            content(shown.episode, isCurrent)
        }
    }
}
