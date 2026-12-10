package com.nuvio.app.features.player

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

@Composable
internal actual fun rememberSeekThumbnailReader(url: String, headers: Map<String, String>): SeekThumbnailReader? {
    val context = LocalContext.current.applicationContext
    return remember(context, url, headers) {
        val scheme = Uri.parse(url).scheme?.lowercase()
        if (Build.VERSION.SDK_INT >= 27 && scheme in setOf("file", "content", "http", "https")) {
            AndroidSeekThumbnailReader(context, url, headers)
        } else null
    }
}

private class AndroidSeekThumbnailReader(
    private val context: Context,
    private val url: String,
    private val headers: Map<String, String>,
) : SeekThumbnailReader {
    private var retriever: MediaMetadataRetriever? = null
    private var failed = false

    override suspend fun frame(positionMs: Long): ImageBitmap? = withContext(Dispatchers.IO) {
        if (failed) return@withContext null
        try {
            val source = retriever ?: MediaMetadataRetriever().also {
                retriever = it
                val uri = Uri.parse(url)
                if (uri.scheme.equals("file", true) || uri.scheme.equals("content", true)) {
                    it.setDataSource(context, uri)
                } else {
                    it.setDataSource(url, headers)
                }
            }
            source.getScaledFrameAtTime(positionMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 180)
                ?.asImageBitmap()
        } catch (_: RuntimeException) {
            failed = true
            null
        }
    }

    override suspend fun close() {
        withContext(NonCancellable + Dispatchers.IO) {
            try {
                retriever?.release()
            } finally {
                retriever = null
            }
        }
    }
}
