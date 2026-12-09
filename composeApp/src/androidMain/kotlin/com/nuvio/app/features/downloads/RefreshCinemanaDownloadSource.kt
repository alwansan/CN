package com.nuvio.app.features.downloads

import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.features.cinemana.CINEMANA_MANIFEST
import com.nuvio.app.features.cinemana.CINEMANA_STREAM_ADDON_ID
import com.nuvio.app.features.cinemana.fetchBuiltinCinemana
import com.nuvio.app.features.cinemana.isCinemanaVideoId
import com.nuvio.app.features.streams.StreamParser
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamSubtitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.security.MessageDigest

internal suspend fun refreshCinemanaDownloadSource(
    item: DownloadItem,
    rejected: List<String>,
    subtitleOnly: Boolean,
): DownloadItem? {
    if (item.cinemanaVariantKey == null) return null
    if (!isCinemanaVideoId(item.videoId) ||
        item.contentType !in setOf("movie", "series")) return null
    return try {
        withTimeoutOrNull(15_000L) {
            val route = buildAddonResourceUrl(CINEMANA_MANIFEST, "download-sources", item.contentType, item.videoId)
            val streams = StreamParser.parse(fetchBuiltinCinemana(route), item.providerName, CINEMANA_STREAM_ADDON_ID)
            if (subtitleOnly) {
                streams.asSequence().mapNotNull { source ->
                    val tracks = refreshCinemanaSubtitleSources(
                        item.videoId, item.sourceSubtitles, source.externalSubtitles, allowPartial = true,
                    )
                        ?: return@mapNotNull null
                    item.copy(sourceSubtitles = tracks).takeIf { tracks != item.sourceSubtitles && subtitleFingerprint(it) !in rejected }
                }.firstOrNull()
            } else chooseCinemanaReplacement(item, streams, rejected)
        }
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        null
    }
}

private val resolutionLabel = Regex("""(?<!\d)(\d{3,4})p\b""", RegexOption.IGNORE_CASE)

internal fun chooseCinemanaReplacement(item: DownloadItem, streams: List<StreamItem>, rejected: List<String>): DownloadItem? {
    val variant = item.cinemanaVariantKey ?: return null
    val height = item.cinemanaHeight ?: resolutionLabel.find(item.streamTitle)?.groupValues?.get(1)?.toIntOrNull()
    val original = item.sourceUrl.toHttpUrlOrNull()
    return streams.asSequence()
        .filter { it.cinemanaVariantKey != null && !it.behaviorHints.hasClearKeys }
        .filter { it.cinemanaVariantKey == variant || (height != null && it.cinemanaHeight == height) }
        .sortedBy { candidate ->
            val url = candidate.playableDirectUrl?.toHttpUrlOrNull()
            when {
                url != null && original != null && url.host == original.host && url.encodedPath == original.encodedPath -> 0
                candidate.cinemanaVariantKey == variant -> 1
                else -> 2
            }
        }
        .mapNotNull { source ->
            val url = source.playableDirectUrl ?: return@mapNotNull null
            if (sourceFingerprint(url) in rejected) return@mapNotNull null
            val subtitles = refreshCinemanaSubtitleSources(item.videoId, item.sourceSubtitles, source.externalSubtitles)
                ?: item.sourceSubtitles
            item.copy(
                sourceUrl = url,
                sourceHeaders = source.behaviorHints.proxyHeaders?.request.orEmpty(),
                sourceSubtitles = subtitles,
            ).takeUnless { it == item }
        }.firstOrNull()
}

internal fun sourceFingerprint(url: String): String =
    MessageDigest.getInstance("SHA-256").digest(url.encodeToByteArray()).joinToString("") { "%02x".format(it) }

internal fun subtitleFingerprint(item: DownloadItem): String =
    "subtitle:${sourceFingerprint(item.sourceSubtitles.joinToString("\n") { it.url })}"

internal fun refreshCinemanaSubtitleSources(
    videoId: String,
    saved: List<StreamSubtitle>,
    fresh: List<StreamSubtitle>,
    allowPartial: Boolean = false,
): List<StreamSubtitle>? {
    val tracks = fresh.associateBy(StreamSubtitle::providerTrackId)
    val legacyTrackId by lazy {
        // The old QuickJS bridge dropped everything after the native video ID.
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(videoId.substringAfter(':').encodeToByteArray())
            .take(10).joinToString("") { "%02x".format(it) }
        "alwan.cinemana:subtitle:$hash"
    }
    return saved.map { old ->
        val id = old.providerTrackId ?: return@map old
        val replacement = tracks[id] ?: if (id == legacyTrackId) {
            val path = old.url.toHttpUrlOrNull()?.newBuilder()?.query(null)?.fragment(null)?.build()
            if (path == null) null else fresh.singleOrNull { candidate ->
                candidate.containerLanguage == old.containerLanguage &&
                    candidate.subtitleFormat == old.subtitleFormat &&
                    candidate.url.toHttpUrlOrNull()?.newBuilder()?.query(null)?.fragment(null)?.build() == path
            }
        } else null
        if (replacement == null) {
            if (allowPartial) return@map old
            return null
        }
        // A restarted Rust job must retain its original subtitle IDs and mux metadata.
        old.copy(url = replacement.url, headers = replacement.headers)
    }
}
