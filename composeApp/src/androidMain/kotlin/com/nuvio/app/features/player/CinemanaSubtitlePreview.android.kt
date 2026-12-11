package com.nuvio.app.features.player

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Process
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit

@Composable
internal actual fun rememberEmbeddedSubtitlePreviewReader(): EmbeddedSubtitlePreviewReader? {
    val context = LocalContext.current.applicationContext
    return remember(context) { AndroidEmbeddedSubtitlePreviewReader(context) }
}

private class AndroidEmbeddedSubtitlePreviewReader(private val context: Context) : EmbeddedSubtitlePreviewReader {
    override suspend fun read(
        url: String, headers: Map<String, String>, index: Int, windowStartMs: Long?,
    ): List<SubtitleSyncCue> =
        withContext(Dispatchers.IO) {
            val uri = Uri.parse(url)
            val local = uri.scheme == "file" || uri.scheme == "content"
            if (!local) {
                return@withContext readOnlineSubtitleWindow(context, uri, headers, index, windowStartMs ?: 0)
            }
            val executable = File(context.applicationInfo.nativeLibraryDir, "libcn_ffmpeg.so")
            if (executable.canExecute()) {
                val extracted = if (uri.scheme == "file") {
                    uri.path?.let { extractFile(executable, it, index) }
                } else {
                    context.contentResolver.openFileDescriptor(uri, "r")?.use { descriptor ->
                        extractFile(executable, "/proc/${Process.myPid()}/fd/${descriptor.fd}", index)
                    }
                }
                if (extracted != null) return@withContext extracted
            }
            // Platform extractors can provide timed text when a streaming or SAF source
            // cannot be opened by the packaged file-only FFmpeg.
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(context, uri, null)
                val tracks = (0 until extractor.trackCount).filter { track ->
                    val mime = extractor.getTrackFormat(track).getString(MediaFormat.KEY_MIME).orEmpty()
                    mime.startsWith("text/") || mime in setOf("application/x-subrip", "application/ttml+xml", "application/x-quicktime-tx3g")
                }
                val track = tracks.getOrNull(index) ?: return@withContext emptyList()
                val mime = extractor.getTrackFormat(track).getString(MediaFormat.KEY_MIME).orEmpty()
                extractor.selectTrack(track)
                val buffer = ByteBuffer.allocate(256 * 1024)
                val result = mutableListOf<SubtitleSyncCue>()
                while (extractor.sampleTime >= 0L) {
                    ensureActive()
                    val start = extractor.sampleTime / 1000L
                    buffer.clear()
                    val size = extractor.readSampleData(buffer, 0)
                    if (size !in 0..buffer.capacity()) break
                    val prefix = if (mime == "application/x-quicktime-tx3g") 2 else 0
                    val textSize = if (prefix == 2 && size >= 2) buffer.getShort(0).toInt() and 0xffff else size
                    val end = (prefix + textSize).coerceAtMost(size)
                    val text = if (end > prefix) PlayerSubtitleCueParser.plainPreviewText(
                        buffer.array().decodeToString(prefix, end),
                    ) else ""
                    extractor.advance()
                    val next = extractor.sampleTime / 1000L
                    if (text.isNotBlank()) result.add(SubtitleSyncCue(start, if (next > start) minOf(next, start + 5000) else start + 3000, text))
                }
                result
            } finally {
                extractor.release()
            }
        }

    private suspend fun extractFile(executable: File, input: String, track: Int): List<SubtitleSyncCue>? =
        extractFile(executable, input, track, "ass", "copy")
            ?: extractFile(executable, input, track, "srt", "srt")

    private suspend fun extractFile(
        executable: File, input: String, track: Int, format: String, codec: String,
    ): List<SubtitleSyncCue>? =
        runInterruptible(Dispatchers.IO) {
            val output = File.createTempFile("cn-preview-", ".$format", context.cacheDir)
            try {
                val process = ProcessBuilder(
                    executable.absolutePath, "-nostdin", "-loglevel", "error", "-y", "-i", input,
                    "-map", "0:s:$track", "-c:s", codec, "-f", format, output.absolutePath,
                ).redirectError(File("/dev/null")).start()
                try {
                    if (!process.waitFor(18, TimeUnit.SECONDS) || process.exitValue() != 0) null
                    else PlayerSubtitleCueParser.parse(output.readText(), output.name)
                } finally {
                    process.destroyForcibly()
                }
            } finally {
                output.delete()
            }
        }
}
