package com.nuvio.app.features.details.components

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.PlatformBackHandler
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_close
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs

@Composable
internal fun CinemanaPosterPreview(
    image: String,
    fallbackImage: String?,
    title: String,
    hazeState: HazeState,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dismiss by rememberUpdatedState(onDismiss)
    val dismissLabel = stringResource(Res.string.action_close)
    var useFallback by remember(image, fallbackImage) { mutableStateOf(false) }
    val imageUrl = if (useFallback) fallbackImage ?: image else image
    var ratio by remember(imageUrl) { mutableFloatStateOf(2f / 3f) }
    PlatformBackHandler(enabled = true) { dismiss() }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize().clipToBounds().semantics {
            onClick(label = dismissLabel) { dismiss(); true }
        },
    ) {
        val posterWidth = minOf(maxWidth * 0.84f, 530.dp, (maxHeight * 0.78f) * ratio)
        val posterHeight = posterWidth / ratio
        val density = LocalDensity.current
        val viewport = with(density) { Size(maxWidth.toPx(), maxHeight.toPx()) }
        val artwork = with(density) { Size(posterWidth.toPx(), posterHeight.toPx()) }
        val scope = rememberCoroutineScope()
        var zoom by remember(imageUrl, viewport, artwork) { mutableFloatStateOf(1f) }
        var translation by remember(imageUrl, viewport, artwork) { mutableStateOf(Offset.Zero) }
        var dragOffset by remember(imageUrl, viewport, artwork) { mutableStateOf(Offset.Zero) }
        var backdropAlpha by remember { mutableFloatStateOf(1f) }
        Box(
            Modifier.fillMaxSize().hazeEffect(state = hazeState) {
                blurRadius = 36.dp
                inputScale = HazeInputScale.Auto
                noiseFactor = 0f
                blurredEdgeTreatment = BlurredEdgeTreatment.Rectangle
                clipToAreasBounds = false
                expandLayerBounds = true
                alpha = backdropAlpha
            },
        )
        Box(
            modifier = Modifier.fillMaxSize()
                .graphicsLayer { alpha = backdropAlpha }
                .background(Color.Black.copy(alpha = 0.14f))
                .pointerInput(imageUrl, viewport, artwork) {
                    var settle: Job? = null
                    var throwing = false
                    val throwDistance = (viewport.height * 0.19f).coerceIn(88.dp.toPx(), 140.dp.toPx())
                    val flickDistance = 28.dp.toPx()
                    val flickVelocity = 900.dp.toPx()
                    val center = Offset(viewport.width / 2f, viewport.height / 2f)

                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        if (throwing) return@awaitEachGesture
                        settle?.cancel()
                        val startedOnPoster = posterPreviewBounds(artwork, viewport, zoom, translation + dragOffset)
                            .contains(down.position)
                        val initialDrag = dragOffset
                        val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
                        var movement = Offset.Zero
                        var scale = 1f
                        var usedPinch = false
                        var dragged = false

                        do {
                            val event = awaitPointerEvent()
                            val first = event.changes.firstOrNull { it.id == down.id }
                            if (first != null) tracker.addPosition(first.uptimeMillis, first.position)
                            val pinch = event.changes.count { it.pressed } > 1
                            usedPinch = usedPinch || pinch
                            val delta = event.calculatePan()
                            val zoomChange = if (pinch) event.calculateZoom() else 1f
                            movement += delta
                            scale *= zoomChange
                            if (!dragged) {
                                val zoomMotion = abs(scale - 1f) * event.calculateCentroidSize(useCurrent = false)
                                dragged = movement.getDistance() > viewConfiguration.touchSlop ||
                                    zoomMotion > viewConfiguration.touchSlop
                            }
                            if (startedOnPoster && dragged) {
                                if (!usedPinch && zoom == 1f) {
                                    dragOffset = initialDrag + movement
                                } else {
                                    val centroid = event.calculateCentroid(useCurrent = false)
                                    if (centroid.isSpecified) {
                                        val newZoom = (zoom * zoomChange).coerceIn(1f, 4f)
                                        val focus = centroid - center
                                        val proposed = focus + (translation + dragOffset - focus) * (newZoom / zoom) + delta
                                        translation = clampPosterPan(proposed, artwork, viewport, newZoom)
                                        dragOffset = Offset.Zero
                                        zoom = newZoom
                                    }
                                }
                            }
                            event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })

                        if (!startedOnPoster && !dragged && !usedPinch) {
                            dismiss()
                            return@awaitEachGesture
                        }
                        throwing = startedOnPoster && dragged && !usedPinch && zoom == 1f &&
                            shouldThrowPoster(movement, tracker.calculateVelocity().y, throwDistance, flickDistance, flickVelocity)
                        if (dragOffset == Offset.Zero && !throwing) return@awaitEachGesture
                        val start = dragOffset
                        val target = if (throwing) {
                            val direction = if (movement.y < 0) -1f else 1f
                            Offset(start.x, direction * (viewport.height + artwork.height) / 2f)
                        } else Offset.Zero
                        settle = scope.launch {
                            animate(0f, 1f, animationSpec = tween(if (throwing) 200 else 180)) { progress, _ ->
                                dragOffset = start + (target - start) * progress
                                if (throwing) backdropAlpha = 1f - progress
                            }
                            if (throwing) dismiss()
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = rememberCinemanaArtworkRequest(imageUrl),
                contentDescription = title,
                modifier = Modifier.width(posterWidth).height(posterHeight).graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                    translationX = translation.x + dragOffset.x
                    translationY = translation.y + dragOffset.y
                },
                contentScale = ContentScale.Fit,
                onError = { if (fallbackImage != null && fallbackImage != image) useFallback = true },
                onSuccess = { result ->
                    val intrinsic = result.painter.intrinsicSize
                    if (intrinsic.isSpecified && intrinsic.width > 0f && intrinsic.height > 0f) {
                        ratio = (intrinsic.width / intrinsic.height).coerceIn(0.35f, 2.4f)
                    }
                },
            )
        }
    }
}

internal fun shouldThrowPoster(
    movement: Offset,
    velocityY: Float,
    throwDistance: Float,
    flickDistance: Float,
    flickVelocity: Float,
): Boolean {
    val vertical = abs(movement.y)
    if (vertical <= abs(movement.x)) return false
    return vertical >= throwDistance ||
        (vertical >= flickDistance && abs(velocityY) >= flickVelocity && movement.y * velocityY > 0f)
}

internal fun clampPosterPan(proposed: Offset, artwork: Size, viewport: Size, zoom: Float): Offset {
    val maxX = ((artwork.width * zoom - viewport.width) / 2f).coerceAtLeast(0f)
    val maxY = ((artwork.height * zoom - viewport.height) / 2f).coerceAtLeast(0f)
    return Offset(proposed.x.coerceIn(-maxX, maxX), proposed.y.coerceIn(-maxY, maxY))
}

internal fun posterPreviewBounds(artwork: Size, viewport: Size, zoom: Float, translation: Offset): Rect {
    val halfWidth = artwork.width * zoom / 2f
    val halfHeight = artwork.height * zoom / 2f
    val center = Offset(viewport.width / 2f, viewport.height / 2f) + translation
    return Rect(center.x - halfWidth, center.y - halfHeight, center.x + halfWidth, center.y + halfHeight)
}
