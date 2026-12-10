package com.nuvio.app.features.player

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
internal fun PlayerSeekThumbnail(url: String, headers: Map<String, String>, positionMs: Long?) {
    val reader = rememberSeekThumbnailReader(url, headers) ?: return
    val bucket by rememberUpdatedState(positionMs?.let { it.coerceAtLeast(0L) / 1000L * 1000L })
    var frame by remember(reader) { mutableStateOf<Pair<Long, ImageBitmap>?>(null) }
    LaunchedEffect(reader) {
        val frames = linkedMapOf<Long, ImageBitmap?>()
        try {
            snapshotFlow { bucket }.conflate().collect { position ->
                if (position == null) return@collect
                val image = if (position in frames) frames[position] else reader.frame(position).also {
                    frames[position] = it
                    if (frames.size > 10) frames.remove(frames.keys.first())
                }
                if (position == bucket && image != null) frame = position to image
            }
        } finally {
            reader.close()
        }
    }
    frame?.takeIf { it.first == bucket }?.second?.let { image ->
        Image(
            bitmap = image,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(144.dp, 81.dp).clip(RoundedCornerShape(8.dp)),
        )
    }
}
