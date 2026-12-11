@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.features.player

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.DummyTrackOutput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.text.CueDecoder
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException

private val defaultPreviewParsers = DefaultSubtitleParserFactory()
private val previewSubtitleParsers = object : SubtitleParser.Factory by defaultPreviewParsers {
    override fun supportsFormat(format: Format): Boolean =
        format.sampleMimeType != MimeTypes.TEXT_SSA && defaultPreviewParsers.supportsFormat(format)
}

/** Probe an independent text track without replacing the main player's selection. */
internal suspend fun readOnlineSubtitleWindow(
    context: Context,
    uri: Uri,
    headers: Map<String, String>,
    index: Int,
    windowStartMs: Long,
): List<SubtitleSyncCue> = runInterruptible(Dispatchers.IO) {
    if (uri.scheme !in setOf("http", "https")) return@runInterruptible emptyList()
    val http = DefaultHttpDataSource.Factory()
        .setConnectTimeoutMs(4_000)
        .setReadTimeoutMs(4_000)
        .setDefaultRequestProperties(sanitizePlaybackHeaders(headers))
    val source = DefaultDataSource.Factory(context, http).createDataSource()
    var remaining = 24 * 1024 * 1024
    val deadline = SystemClock.elapsedRealtime() + 12_000L
    val reader = DataReader { buffer, offset, count ->
        if (count == 0) 0
        else if (remaining <= 0 || SystemClock.elapsedRealtime() > deadline) throw EOFException("Subtitle preview window limit")
        else source.read(buffer, offset, count.coerceAtMost(remaining)).also { if (it > 0) remaining -= it }
    }
    var opened = false
    fun inputAt(position: Long): DefaultExtractorInput {
        if (opened) source.close()
        opened = true
        val length = source.open(DataSpec.Builder().setUri(uri).setPosition(position).build())
        return DefaultExtractorInput(reader, position, if (length < 0) C.LENGTH_UNSET.toLong() else position + length)
    }
    var extractor: Extractor? = null
    val output = PreviewExtractorOutput(index)
    try {
        var input = inputAt(0)
        val candidates = DefaultExtractorsFactory().setSubtitleParserFactory(previewSubtitleParsers)
            .setTextTrackTranscodingEnabled(true)
            .createExtractors(uri, source.responseHeaders)
        for (candidate in candidates) {
            val matches = try {
                candidate.sniff(input)
            } catch (_: EOFException) {
                false
            } finally {
                input.resetPeekPosition()
            }
            if (matches) {
                extractor = candidate
                break
            }
        }
        val media = extractor ?: return@runInterruptible emptyList()
        val seek = PositionHolder()
        val startUs = windowStartMs * 1_000L
        val cutoffUs = startUs + 42_000_000L
        var selectedWindow = startUs == 0L
        media.init(output)
        while (!Thread.currentThread().isInterrupted && SystemClock.elapsedRealtime() < deadline) {
            when (media.read(input, seek)) {
                Extractor.RESULT_END_OF_INPUT -> break
                Extractor.RESULT_SEEK -> input = inputAt(seek.position)
            }
            val map = output.seekMap
            if (!selectedWindow && map?.isSeekable == true && output.hasTextTracks) {
                val point = map.getSeekPoints(startUs).first
                media.seek(point.position, startUs)
                output.resetWindow()
                input = inputAt(point.position)
                selectedWindow = true
            }
            if (output.done && output.selected == null) break
            if (selectedWindow && output.latestMediaTimeUs > cutoffUs) break
        }
    } catch (_: IOException) {
        // A large or unseekable stream can still provide useful cues before the limit.
    } finally {
        extractor?.release()
        if (opened) source.close()
    }
    output.selected?.cues.orEmpty().asSequence().filter { it.endTimeMs >= windowStartMs }
        .distinct().sortedBy { it.startTimeMs }.toList()
}

private class PreviewExtractorOutput(private val trackIndex: Int) : ExtractorOutput {
    private val textTracks = linkedMapOf<Int, PreviewCueOutput>()
    var seekMap: SeekMap? = null
        private set
    var done = false
        private set
    var latestMediaTimeUs = 0L
        private set
    val hasTextTracks get() = textTracks.isNotEmpty()
    val selected get() = textTracks.values.elementAtOrNull(trackIndex)

    override fun track(id: Int, type: Int): TrackOutput {
        if (type == C.TRACK_TYPE_TEXT) {
            return textTracks.getOrPut(id) {
                if (textTracks.size == trackIndex) PreviewCueOutput() else PreviewCueOutput(discard = true)
            }
        }
        return object : TrackOutput by DummyTrackOutput() {
            override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
                latestMediaTimeUs = maxOf(latestMediaTimeUs, timeUs)
            }
        }
    }

    override fun endTracks() { done = true }

    override fun seekMap(seekMap: SeekMap) { this.seekMap = seekMap }

    fun resetWindow() {
        latestMediaTimeUs = 0L
        selected?.reset()
    }
}

private class PreviewCueOutput(private val discard: Boolean = false) : TrackOutput {
    private val dummy = DummyTrackOutput()
    private val decoder = CueDecoder()
    private val pending = ByteArrayOutputStream()
    private var canDecode = false
    private var assFields: List<String>? = null
    val cues = mutableListOf<SubtitleSyncCue>()

    override fun format(format: Format) {
        assFields = format.initializationData.firstOrNull()
            ?.takeIf { format.sampleMimeType == MimeTypes.TEXT_SSA && !discard }
            ?.decodeToString()?.let(PlayerSubtitleCueParser::assFormatFields)
        canDecode = !discard && (format.sampleMimeType == MimeTypes.APPLICATION_MEDIA3_CUES || assFields != null)
    }

    override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
        if (!canDecode || length > 512 * 1024 - pending.size()) {
            return dummy.sampleData(input, length, allowEndOfInput, sampleDataPart)
        }
        val data = ByteArray(length)
        val read = input.read(data, 0, length)
        if (read == C.RESULT_END_OF_INPUT && !allowEndOfInput) throw EOFException()
        if (read > 0) pending.write(data, 0, read)
        return read
    }

    override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
        if (!canDecode || length > 512 * 1024 - pending.size()) {
            dummy.sampleData(data, length, sampleDataPart)
            return
        }
        pending.write(data.data, data.position, length)
        data.skipBytes(length)
    }

    override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
        if (!canDecode || pending.size() == 0) return
        val data = pending.toByteArray()
        pending.reset()
        val start = data.size - offset - size
        if (offset in 1..data.size) pending.write(data, data.size - offset, offset)
        if (start < 0 || size <= 0 || offset < 0 || cryptoData != null) return
        assFields?.let { fields ->
            val sample = data.decodeToString(start, start + size)
            PlayerSubtitleCueParser.parseAssSample(sample, fields, timeUs / 1_000L)?.let(cues::add)
            return
        }
        val timed = runCatching { decoder.decode(timeUs, data, start, size) }.getOrNull() ?: return
        val text = timed.cues.mapNotNull { it.text?.toString()?.let(PlayerSubtitleCueParser::plainPreviewText) }
            .filter(String::isNotBlank).joinToString("\n")
        if (text.isBlank()) return
        val startMs = timed.startTimeUs / 1_000L
        val endMs = if (timed.endTimeUs == C.TIME_UNSET) startMs + 3_000L else timed.endTimeUs / 1_000L
        cues += SubtitleSyncCue(startMs, endMs, text)
    }

    fun reset() { pending.reset(); cues.clear() }
}
