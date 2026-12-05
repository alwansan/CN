package com.nuvio.app.features.details.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.PlatformBackHandler
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_close
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun CinemanaPosterPreview(
    image: String,
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dismiss by rememberUpdatedState(onDismiss)
    val dismissLabel = stringResource(Res.string.action_close)
    var ratio by remember(image) { mutableFloatStateOf(2f / 3f) }
    PlatformBackHandler(enabled = true) { dismiss() }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize().clipToBounds().background(
            Brush.verticalGradient(
                0f to Color.Black.copy(alpha = 0.24f),
                0.25f to Color.Black.copy(alpha = 0.41f),
                0.72f to Color.Black.copy(alpha = 0.49f),
                1f to Color.Black.copy(alpha = 0.54f),
            ),
        ).semantics {
            onClick(label = dismissLabel) { dismiss(); true }
        },
    ) {
        val posterWidth = minOf(maxWidth * 0.84f, 530.dp, (maxHeight * 0.78f) * ratio)
        val posterHeight = posterWidth / ratio
        val density = LocalDensity.current
        val viewport = with(density) { Size(maxWidth.toPx(), maxHeight.toPx()) }
        val artwork = with(density) { Size(posterWidth.toPx(), posterHeight.toPx()) }
        var zoom by remember(image, viewport, artwork) { mutableFloatStateOf(1f) }
        var translation by remember(image, viewport, artwork) { mutableStateOf(Offset.Zero) }
        Box(
            modifier = Modifier.fillMaxSize()
                .pointerInput(image, viewport, artwork) {
                    detectTransformGestures(panZoomLock = true) { centroid, pan, change, _ ->
                        val newZoom = (zoom * change).coerceIn(1f, 4f)
                        val focus = centroid - Offset(viewport.width / 2f, viewport.height / 2f)
                        val proposed = focus + (translation - focus) * (newZoom / zoom) + pan
                        translation = if (newZoom == 1f) Offset.Zero else clampPosterPan(proposed, artwork, viewport, newZoom)
                        zoom = newZoom
                    }
                }
                .pointerInput(image, viewport, artwork) {
                    detectTapGestures { point ->
                        if (!posterPreviewBounds(artwork, viewport, zoom, translation).contains(point)) dismiss()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = image,
                contentDescription = title,
                modifier = Modifier.width(posterWidth).height(posterHeight).graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                    translationX = translation.x
                    translationY = translation.y
                },
                contentScale = ContentScale.Fit,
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
