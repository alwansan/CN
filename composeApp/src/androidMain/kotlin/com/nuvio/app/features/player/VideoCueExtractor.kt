@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.features.player

import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mkv.EbmlProcessor
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser
import com.nuvio.tv.libass.media.AssHandler
import com.nuvio.tv.libass.media.extractor.AssMatroskaExtractor

// Media3 1.8 ignores CueTrack. A subtitle-only cluster can start mid-GOP, leaving
// the decoder no reference frame until the *next* keyframe. Keep Media3's own
// timecode scaling and segment offsets, but feed it complete video pairs only.
internal class VideoCueIndex {
    private var number = -1L
    private var type = -1L
    private var video = -1L
    private var time = -1L
    private var track = -1L
    private var cluster = -1L
    private var videoCluster = -1L

    fun consume(id: Int, value: Long): Boolean {
        when (id) {
            0xD7 -> number = value
            0x83 -> type = value
            0xF7 -> { track = value; return true }
            0xB3 -> if (video > 0) { time = value; return true }
            0xF1 -> if (video > 0) { cluster = value; return true }
        }
        return false
    }

    inline fun finish(id: Int, emit: (Int, Long) -> Unit) {
        when (id) {
            0xAE -> { // TrackEntry
                if (type == 1L && video < 0) video = number
                number = -1L
                type = -1L
            }
            0xB7 -> { // CueTrackPositions: child order is not significant.
                if (video > 0 && track == video && videoCluster < 0) videoCluster = cluster
                track = -1L
                cluster = -1L
            }
            0xBB -> {
                if (time >= 0 && videoCluster >= 0) {
                    emit(0xB3, time)
                    emit(0xF1, videoCluster)
                }
                time = -1L
                videoCluster = -1L
            }
        }
    }
}

internal class VideoCueAssExtractor(parser: SubtitleParser.Factory, handler: AssHandler) :
    AssMatroskaExtractor(parser, handler) {
    private val cues = VideoCueIndex()
    override fun getElementType(id: Int) =
        if (id == 0xF7) EbmlProcessor.ELEMENT_TYPE_UNSIGNED_INT else super.getElementType(id)
    override fun integerElement(id: Int, value: Long) {
        if (!cues.consume(id, value)) super.integerElement(id, value)
    }
    override fun endMasterElement(id: Int) {
        cues.finish(id) { field, value -> super.integerElement(field, value) }
        super.endMasterElement(id)
    }
}

private class VideoCueExtractor : MatroskaExtractor(DefaultSubtitleParserFactory()) {
    private val cues = VideoCueIndex()
    override fun getElementType(id: Int) =
        if (id == 0xF7) EbmlProcessor.ELEMENT_TYPE_UNSIGNED_INT else super.getElementType(id)
    override fun integerElement(id: Int, value: Long) {
        if (!cues.consume(id, value)) super.integerElement(id, value)
    }
    override fun endMasterElement(id: Int) {
        cues.finish(id) { field, value -> super.integerElement(field, value) }
        super.endMasterElement(id)
    }
}

internal fun ExtractorsFactory.withVideoCues() = ExtractorsFactory {
    createExtractors().also { all ->
        all.forEachIndexed { i, extractor ->
            if (extractor.underlyingImplementation is MatroskaExtractor) {
                all[i] = extractor.replaceInnermostExtractor(VideoCueExtractor())
            }
        }
    }
}
