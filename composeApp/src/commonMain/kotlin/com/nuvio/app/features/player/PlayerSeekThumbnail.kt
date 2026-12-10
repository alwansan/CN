package com.nuvio.app.features.player

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.conflate

internal interface SeekThumbnailReader {
    suspend fun frame(positionMs: Long): ImageBitmap?
    suspend fun close()
}

@Composable
internal expect fun rememberSeekThumbnailReader(url: String, headers: Map<String, String>): SeekThumbnailReader?

@Composable
internal fun rememberPlayerSeekFrame(url: String, headers: Map<String, String>, positionMs: Long?, durationMs: Long): ImageBitmap? {
    val reader = rememberSeekThumbnailReader(url, headers) ?: return null
    val bucket by rememberUpdatedState(positionMs?.let { it.coerceAtLeast(0L) / 1000L * 1000L })
    val lastPlayableMs by rememberUpdatedState((durationMs - 1).coerceAtLeast(0L))
    var frame by remember(reader) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(reader) {
        val frames = linkedMapOf<Long, ImageBitmap?>()
        try {
            snapshotFlow { bucket }.conflate().collect { position ->
                if (position == null) {
                    frame = null
                    return@collect
                }
                val image = if (frames.containsKey(position)) frames.remove(position)
                    else reader.frame((position + 500L).coerceAtMost(lastPlayableMs))
                frames[position] = image
                if (frames.size > 60) frames.remove(frames.keys.first())
                if (image != null && bucket != null && (position == bucket || frame == null)) frame = image
            }
        } finally {
            reader.close()
        }
    }
    return frame.takeIf { positionMs != null }
}

@Composable
internal fun PlayerSeekThumbnail(
    frame: ImageBitmap?, positionMs: Long?, durationMs: Long, sizePercent: Int, rightToLeft: Boolean,
) {
    if (frame == null || positionMs == null || durationMs <= 0L) return
    BoxWithConstraints(Modifier.fillMaxWidth().height(0.dp)) {
        val width = (144.dp * (sizePercent / 100f)).coerceAtMost(maxWidth * 0.65f)
        val fraction = (positionMs.toDouble() / durationMs).coerceIn(0.0, 1.0).toFloat()
        val physicalFraction = if (rightToLeft) 1f - fraction else fraction
        val left = (maxWidth * physicalFraction - width / 2).coerceIn(0.dp, maxWidth - width)
        Column(
            Modifier.align(Alignment.BottomCenter)
                .absoluteOffset(x = left - (maxWidth - width) / 2, y = (-4).dp)
                .wrapContentHeight(Alignment.Bottom, unbounded = true)
                .clip(RoundedCornerShape(8.dp))
                .background(Color.Black.copy(alpha = 0.78f)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(frame, contentDescription = null, modifier = Modifier.size(width, width * 9 / 16), contentScale = ContentScale.Fit)
            Text(
                formatPlaybackTime(positionMs),
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}
